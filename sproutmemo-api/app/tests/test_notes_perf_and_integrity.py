import io
import json
import os
import subprocess
from sqlalchemy import event

from app.core.config import settings

from app.core.security import get_password_hash
from app.models.note import Note, Attachment, AttachmentRole
from app.models.system import Semester, Subject, SemesterSubject, QuestionSource, Stage
from app.models.user import User, Student


def _setup_student(client, db, username: str):
    pwd_hash = get_password_hash("password123")
    student = User(username=username, password_hash=pwd_hash, role="STUDENT", nickname="小明")
    db.add(student)
    db.flush()
    db.add(Student(user_id=student.id, enrollment_year=2024, semester_offset=0))

    stage = Stage(name=f"小学_{username}", sort_order=1, is_active=True)
    db.add(stage)
    db.flush()

    semester = Semester(name=f"小二上_{username}", stage_id=stage.id, is_active=True)
    subject = Subject(subject_name=f"数学_{username}")
    db.add(semester)
    db.add(subject)
    db.flush()
    db.add(SemesterSubject(semester_id=semester.id, subject_id=subject.id, is_active=True))
    db.commit()

    login_res = client.post("/api/v1/auth/login", json={"username": username, "password": "password123"})
    token = login_res.json()["data"]["access_token"]
    return {
        "headers": {"Authorization": f"Bearer {token}"},
        "student_id": student.id,
        "stage_id": stage.id,
        "semester_id": semester.id,
        "subject_id": subject.id,
    }


def test_symmetric_qa_integrity_and_legacy_metadata_compat(client, db, auth_headers=None):
    ctx = _setup_student(client, db, "student_qa_guard")
    roles = client.get("/api/v1/notes/attachment-roles", headers=ctx["headers"]).json()["data"]["items"]
    default_role = next(r for r in roles if r["is_default"] is True)
    spoiler_role = next(r for r in roles if r["is_spoiler"] is True)

    base = {
        "semester_id": str(ctx["semester_id"]),
        "subject_id": str(ctx["subject_id"]),
        "source_paper_name": "对称校验测试",
        "mastery_level": "CLUELESS",
    }
    _img = lambda name: (name, io.BytesIO(b"img-bytes"), "image/png")

    # 1. Question text + spoiler-only answer image is ALLOWED
    ok_text_q_img_a = client.post(
        "/api/v1/notes",
        data={**base, "auxiliary_text": "已知 a+b=5，求 a", "image_role_ids": [str(spoiler_role["id"])]},
        files=[("images", _img("ans_only.png"))],
        headers=ctx["headers"],
    )
    assert ok_text_q_img_a.status_code == 200
    created = ok_text_q_img_a.json()["data"]
    assert created["attachments"][0]["role"]["is_spoiler"] is True

    # 2. Question image only (no answer_text, no spoiler attachment) -> HTTP 400
    missing_answer = client.post(
        "/api/v1/notes",
        data={**base, "auxiliary_text": "只有题没有答", "image_role_ids": [str(default_role["id"])]},
        files=[("images", _img("q_only.png"))],
        headers=ctx["headers"],
    )
    assert missing_answer.status_code == 400

    # 3. Pure empty question & answer -> HTTP 400
    missing_both = client.post("/api/v1/notes", data=base, headers=ctx["headers"])
    assert missing_both.status_code == 400

    # 4. Content-modifying PUT clearing answer_text when no spoiler attachment remains -> HTTP 400
    att_id = created["attachments"][0]["id"]
    clear_answer_put = client.put(
        f"/api/v1/notes/{created['id']}",
        data={
            "answer_text": "",
            "delete_attachment_ids": [att_id],
            "sync_base_time": created["updated_at"],
        },
        headers=ctx["headers"],
    )
    assert clear_answer_put.status_code == 400

    # 5. Legacy note without answer: metadata-only PUT succeeds, content PUT without answer fails
    legacy_note = Note(
        student_id=ctx["student_id"],
        semester_id=ctx["semester_id"],
        subject_id=ctx["subject_id"],
        auxiliary_text="历史无答案题",
        answer_text=None,
        difficulty_stars=2.0,
        mastery_level="CLUELESS",
        exclude_from_review=False,
    )
    db.add(legacy_note)
    db.commit()
    db.refresh(legacy_note)

    meta_only_put = client.put(
        f"/api/v1/notes/{legacy_note.id}",
        data={
            "difficulty_stars": "4.0",
            "mastery_level": "PARTIAL",
            "exclude_from_review": "true",
            "sync_base_time": legacy_note.updated_at.isoformat(),
            "force": "true",
        },
        headers=ctx["headers"],
    )
    assert meta_only_put.status_code == 200
    assert meta_only_put.json()["data"]["difficulty_stars"] == 4.0

    content_put_no_answer = client.put(
        f"/api/v1/notes/{legacy_note.id}",
        data={
            "auxiliary_text": "改了题干但仍没补答案",
            "sync_base_time": meta_only_put.json()["data"]["updated_at"],
        },
        headers=ctx["headers"],
    )
    assert content_put_no_answer.status_code == 400


def test_list_notes_eager_loading_no_n_plus_one(client, db):
    ctx = _setup_student(client, db, "student_perf_test")
    source = QuestionSource(
        student_id=ctx["student_id"],
        semester_id=ctx["semester_id"],
        subject_id=ctx["subject_id"],
        name="计算专项",
        source_type="BOOK",
        category_code="DAILY_HW",
    )
    db.add(source)
    db.flush()

    default_role = db.query(AttachmentRole).filter(AttachmentRole.is_default == True).first()
    spoiler_role = db.query(AttachmentRole).filter(AttachmentRole.is_spoiler == True).first()

    for idx in range(6):
        n = Note(
            student_id=ctx["student_id"],
            semester_id=ctx["semester_id"],
            subject_id=ctx["subject_id"],
            question_source_id=source.id,
            auxiliary_text=f"题目 {idx}",
            answer_text=f"答案 {idx}",
            difficulty_stars=3.0,
            mastery_level="CLUELESS",
        )
        db.add(n)
        db.flush()
        db.add(
            Attachment(
                note_id=n.id,
                role_id=default_role.id,
                file_type="IMAGE",
                storage_path=f"2026/08/06/q_{idx}.jpg",
                original_name=f"q_{idx}.jpg",
                file_size=123,
                sort_order=0,
            )
        )
        db.add(
            Attachment(
                note_id=n.id,
                role_id=spoiler_role.id,
                file_type="VIDEO",
                storage_path=f"2026/08/06/a_{idx}.mp4",
                original_name=f"a_{idx}.mp4",
                file_size=456,
                sort_order=1,
            )
        )
    db.commit()

    sql_statements = []

    def _before_execute(conn, cursor, statement, parameters, context, executemany):
        sql_statements.append(statement)

    engine = db.get_bind()
    event.listen(engine, "before_cursor_execute", _before_execute)
    try:
        res = client.get("/api/v1/notes?page=1&size=10", headers=ctx["headers"])
    finally:
        event.remove(engine, "before_cursor_execute", _before_execute)

    assert res.status_code == 200
    payload = res.json()["data"]
    assert payload["total"] == 6
    assert len(payload["items"]) == 6
    first_item = payload["items"][0]
    assert first_item["student_name"] == "小明"
    assert first_item["stage_name"] == "小学_student_perf_test"
    assert first_item["question_source_name"] == "计算专项"
    assert len(first_item["attachments"]) == 2
    assert len(sql_statements) <= 4, f"Expected O(1) SQL queries (<=4), got {len(sql_statements)}: {sql_statements}"


def test_image_thumbnail_lifecycle_and_degradation(client, db, tmp_path, monkeypatch):
    from app.services import thumbnail_service

    monkeypatch.setattr(settings, "UPLOAD_DIR", str(tmp_path))
    ctx = _setup_student(client, db, "student_thumb_test")
    roles = client.get("/api/v1/notes/attachment-roles", headers=ctx["headers"]).json()["data"]["items"]
    default_role = next(r for r in roles if r["is_default"] is True)
    spoiler_role = next(r for r in roles if r["is_spoiler"] is True)

    def _fake_ffmpeg(cmd, capture_output=True, check=False, timeout=15):
        out_path = cmd[-1]
        os.makedirs(os.path.dirname(out_path), exist_ok=True)
        with open(out_path, "wb") as f:
            f.write(b"\xff\xd8\xff\xe0thumb-jpeg\xff\xd9")
        return subprocess.CompletedProcess(cmd, 0, b"", b"")

    monkeypatch.setattr(thumbnail_service.subprocess, "run", _fake_ffmpeg)

    # 1. Upload IMAGE + AUDIO + text -> IMAGE gets _thumb.jpg, AUDIO stays None
    create_res = client.post(
        "/api/v1/notes",
        data={
            "semester_id": str(ctx["semester_id"]),
            "subject_id": str(ctx["subject_id"]),
            "source_paper_name": "缩略图生命周期卷",
            "auxiliary_text": "题干保留",
            "answer_text": "答案保留",
            "mastery_level": "CLUELESS",
            "image_role_ids": [str(default_role["id"])],
            "audio_role_ids": [str(spoiler_role["id"])],
        },
        files=[
            ("images", ("orig.png", io.BytesIO(b"fake-png-bytes"), "image/png")),
            ("audios", ("voice.m4a", io.BytesIO(b"fake-audio-bytes"), "audio/mp4")),
        ],
        headers=ctx["headers"],
    )
    assert create_res.status_code == 200
    created = create_res.json()["data"]
    img_att = next(a for a in created["attachments"] if a["file_type"] == "IMAGE")
    aud_att = next(a for a in created["attachments"] if a["file_type"] == "AUDIO")
    assert img_att["thumbnail_path"] is not None
    assert img_att["thumbnail_path"].endswith("_thumb.jpg")
    assert aud_att["thumbnail_path"] is None
    thumb1_abs = os.path.join(settings.UPLOAD_DIR, img_att["thumbnail_path"])
    assert os.path.isfile(thumb1_abs)

    # List endpoint exposes thumbnail_path
    list_res = client.get("/api/v1/notes?page=1&size=10", headers=ctx["headers"])
    assert list_res.status_code == 200
    listed_img = next(a for a in list_res.json()["data"]["items"][0]["attachments"] if a["id"] == img_att["id"])
    assert listed_img["thumbnail_path"] == img_att["thumbnail_path"]

    # 2. In-place replace regenerates thumbnail and removes old thumbnail file
    replace_res = client.put(
        f"/api/v1/notes/{created['id']}",
        data={
            "sync_base_time": created["updated_at"],
            "replace_attachment_ids": [img_att["id"]],
        },
        files=[("replace_images", ("replaced.jpg", io.BytesIO(b"new-jpeg-bytes"), "image/jpeg"))],
        headers=ctx["headers"],
    )
    assert replace_res.status_code == 200
    replaced_data = replace_res.json()["data"]
    replaced_img = next(a for a in replaced_data["attachments"] if a["id"] == img_att["id"])
    assert replaced_img["thumbnail_path"] is not None
    assert replaced_img["thumbnail_path"] != img_att["thumbnail_path"]
    thumb2_abs = os.path.join(settings.UPLOAD_DIR, replaced_img["thumbnail_path"])
    assert os.path.isfile(thumb2_abs)
    assert not os.path.exists(thumb1_abs)

    # 3. Rotate regenerates thumbnail and removes previous thumbnail file
    rotate_res = client.put(
        f"/api/v1/notes/{created['id']}",
        data={
            "sync_base_time": replaced_data["updated_at"],
            "attachment_metadata": json.dumps([
                {"id": img_att["id"], "rotation": 90},
            ]),
        },
        headers=ctx["headers"],
    )
    assert rotate_res.status_code == 200
    rotated_data = rotate_res.json()["data"]
    rotated_img = next(a for a in rotated_data["attachments"] if a["id"] == img_att["id"])
    assert rotated_img["thumbnail_path"] is not None
    assert rotated_img["thumbnail_path"] != replaced_img["thumbnail_path"]
    thumb3_abs = os.path.join(settings.UPLOAD_DIR, rotated_img["thumbnail_path"])
    assert os.path.isfile(thumb3_abs)
    assert not os.path.exists(thumb2_abs)

    # 4. Deleting the IMAGE attachment removes its physical thumbnail from disk
    delete_res = client.put(
        f"/api/v1/notes/{created['id']}",
        data={
            "sync_base_time": rotated_data["updated_at"],
            "delete_attachment_ids": [img_att["id"]],
        },
        headers=ctx["headers"],
    )
    assert delete_res.status_code == 200
    assert not os.path.exists(thumb3_abs)

    # 5. Rollback cleanup when validation fails after saving files/thumbnails
    before_files = {
        os.path.relpath(os.path.join(root, f), settings.UPLOAD_DIR)
        for root, _, files in os.walk(settings.UPLOAD_DIR)
        for f in files
    }
    bad_note_res = client.post(
        "/api/v1/notes",
        data={
            "semester_id": str(ctx["semester_id"]),
            "subject_id": str(ctx["subject_id"]),
            "source_paper_name": "回滚清理卷",
            "auxiliary_text": "只有题没有答",
            "mastery_level": "CLUELESS",
            "image_role_ids": [str(default_role["id"])],
        },
        files=[("images", ("rollback.jpg", io.BytesIO(b"rollback-bytes"), "image/jpeg"))],
        headers=ctx["headers"],
    )
    assert bad_note_res.status_code == 400
    after_files = {
        os.path.relpath(os.path.join(root, f), settings.UPLOAD_DIR)
        for root, _, files in os.walk(settings.UPLOAD_DIR)
        for f in files
    }
    assert after_files == before_files

    # 6. Graceful degradation when ffmpeg fails/missing
    def _missing_ffmpeg(*args, **kwargs):
        raise FileNotFoundError("ffmpeg not found")

    monkeypatch.setattr(thumbnail_service.subprocess, "run", _missing_ffmpeg)
    degrade_res = client.post(
        "/api/v1/notes",
        data={
            "semester_id": str(ctx["semester_id"]),
            "subject_id": str(ctx["subject_id"]),
            "source_paper_name": "降级放行卷",
            "answer_text": "文字答案",
            "mastery_level": "CLUELESS",
            "image_role_ids": [str(default_role["id"])],
        },
        files=[("images", ("nofail.jpg", io.BytesIO(b"orig-bytes"), "image/jpeg"))],
        headers=ctx["headers"],
    )
    assert degrade_res.status_code == 200
    degraded_img = degrade_res.json()["data"]["attachments"][0]
    assert degraded_img["thumbnail_path"] is None


