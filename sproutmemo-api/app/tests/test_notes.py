import io
import pytest
import uuid
from datetime import datetime, timezone
from app.models.user import User, Student
from app.models.note import Note, Attachment, AttachmentRole
from app.models.system import Semester, Subject, SemesterSubject, QuestionSource
from app.core.security import get_password_hash


@pytest.fixture
def auth_headers(client, db):
    # Create student
    pwd_hash = get_password_hash("password123")
    
    student = User(username="student_notes", password_hash=pwd_hash, role="STUDENT")
    db.add(student)
    db.flush()
    db.add(Student(user_id=student.id, enrollment_year=2024, semester_offset=0))
    
    # Create semester & subject
    semester = Semester(name="小二上", is_active=True)
    subject = Subject(subject_name="数学")
    db.add(semester)
    db.add(subject)
    db.flush()

    # Link student to subject for this semester
    assoc = SemesterSubject(semester_id=semester.id, subject_id=subject.id, is_active=True)
    db.add(assoc)
    
    db.commit()

    # Login student
    login_res = client.post("/api/v1/auth/login", json={"username": "student_notes", "password": "password123"})
    student_token = login_res.json()["data"]["access_token"]

    return {
        "student": {"Authorization": f"Bearer {student_token}"},
        "student_id": student.id,
        "semester_id": semester.id,
        "subject_id": subject.id,
    }


def test_notes_crud_and_concurrency(client, db, auth_headers):
    # 1. Create question source first
    source = QuestionSource(
        student_id=auth_headers["student_id"],
        semester_id=auth_headers["semester_id"],
        subject_id=auth_headers["subject_id"],
        name="数学口算题"
    )
    db.add(source)
    db.commit()

    # Create dummy file bytes for upload
    dummy_img = io.BytesIO(b"dummy image content")
    dummy_img.name = "test_image.png"

    dummy_aud = io.BytesIO(b"dummy audio content")
    dummy_aud.name = "test_audio.mp3"

    # 2. Create Note
    form_data = {
        "semester_id": str(auth_headers["semester_id"]),
        "subject_id": str(auth_headers["subject_id"]),
        "question_source_id": str(source.id),
        "source_paper_name": "单元试卷一",
        "unit_name": "第一单元",
        "page_number": "第12页",
        "auxiliary_text": "<p>求 x 的值</p>",
        "answer_text": "x = 2",
        "difficulty_stars": 3.5,
        "mastery_level": "PARTIAL",
        "exclude_from_review": "false",
        "student_id": str(auth_headers["student_id"])
    }

    files = [
        ("images", (dummy_img.name, dummy_img, "image/png")),
        ("audios", (dummy_aud.name, dummy_aud, "audio/mp3"))
    ]

    response = client.post(
        "/api/v1/notes",
        data=form_data,
        files=files,
        headers=auth_headers["student"]
    )
    assert response.status_code == 200
    res_data = response.json()["data"]
    note_id = res_data["id"]
    
    # Confirm DB values and HTML sanitation
    assert res_data["auxiliary_text"] == "<p>求 x 的值</p>"  # nh3 should allow basic tags
    assert len(res_data["attachments"]) == 2
    
    import re
    # Verify new date-partitioned storage path format YYYY/MM/DD/uuid.ext
    assert res_data["attachments"][0]["file_type"] == "IMAGE"
    assert re.match(r"^\d{4}/\d{2}/\d{2}/[0-9a-f]{32}\.png$", res_data["attachments"][0]["storage_path"])
    
    assert res_data["attachments"][1]["file_type"] == "AUDIO"
    assert re.match(r"^\d{4}/\d{2}/\d{2}/[0-9a-f]{32}\.mp3$", res_data["attachments"][1]["storage_path"])
    
    assert res_data["semester_id"] == str(auth_headers["semester_id"])
    assert res_data["subject_id"] == str(auth_headers["subject_id"])
    assert res_data["question_source_id"] == str(source.id)

    # Keep track of updated_at and sync_base_time for concurrency checks
    updated_at_str = res_data["updated_at"]

    # 3. Retrieve note details
    response_details = client.get(f"/api/v1/notes/{note_id}", headers=auth_headers["student"])
    assert response_details.status_code == 200
    assert response_details.json()["data"]["difficulty_stars"] == 3.5

    # 4. Perform an update (success case, sync_base_time matches updated_at)
    update_form = {
        "difficulty_stars": 4.5,
        "sync_base_time": updated_at_str,
        "force": "false"
      }
    response_update = client.put(
        f"/api/v1/notes/{note_id}",
        data=update_form,
        headers=auth_headers["student"]
    )
    assert response_update.status_code == 200
    new_data = response_update.json()["data"]
    assert new_data["difficulty_stars"] == 4.5
    
    # Capture new update time
    new_updated_at_str = new_data["updated_at"]

    # 5. Perform a concurrent update (fail case, using outdated sync_base_time)
    outdated_update_form = {
        "difficulty_stars": 5.0,
        "sync_base_time": updated_at_str,  # Old sync time before the first update!
        "force": "false"
    }
    response_conflict = client.put(
        f"/api/v1/notes/{note_id}",
        data=outdated_update_form,
        headers=auth_headers["student"]
    )
    assert response_conflict.status_code == 409
    assert response_conflict.json()["code"] == 409
    assert "force=true" in response_conflict.json()["msg"]

    # 6. Force override concurrent update (success case, using force=true)
    force_update_form = {
        "difficulty_stars": 5.0,
        "sync_base_time": updated_at_str,  # Old sync time
        "force": "true"
    }
    response_force = client.put(
        f"/api/v1/notes/{note_id}",
        data=force_update_form,
        headers=auth_headers["student"]
    )
    assert response_force.status_code == 200
    assert response_force.json()["data"]["difficulty_stars"] == 5.0

    # 6.5. Persistent rotation of an existing IMAGE attachment in View Mode
    img_att_id = res_data["attachments"][0]["id"]
    old_storage_path = res_data["attachments"][0]["storage_path"]
    response_rotate = client.post(
        f"/api/v1/notes/{note_id}/attachments/{img_att_id}/rotate",
        json={"angle": 90},
        headers=auth_headers["student"]
    )
    assert response_rotate.status_code == 200
    rotated_note_data = response_rotate.json()["data"]
    rotated_img_att = next(a for a in rotated_note_data["attachments"] if a["id"] == img_att_id)
    assert rotated_img_att["storage_path"] != old_storage_path
    assert re.match(r"^\d{4}/\d{2}/\d{2}/[0-9a-f]{32}\.png$", rotated_img_att["storage_path"])

    # 6.6. Update note changing semester_id + source_paper_name + attachment_metadata rotation
    import json
    sem2 = Semester(name="小二下", is_active=True)
    db.add(sem2)
    db.flush()
    db.add(SemesterSubject(semester_id=sem2.id, subject_id=auth_headers["subject_id"], is_active=True))
    db.commit()

    meta_json = json.dumps([{"id": img_att_id, "title": "旋转后图片", "sort_order": 0, "rotation": 90}])
    response_sem_change = client.put(
        f"/api/v1/notes/{note_id}",
        data={
            "semester_id": str(sem2.id),
            "subject_id": str(auth_headers["subject_id"]),
            "source_paper_name": "期末综合卷",
            "paper_category": "DAILY_HW",
            "attachment_metadata": meta_json,
            "sync_base_time": rotated_note_data["updated_at"],
            "force": "true"
        },
        headers=auth_headers["student"]
    )
    assert response_sem_change.status_code == 200
    sem_changed_data = response_sem_change.json()["data"]
    assert sem_changed_data["semester_id"] == str(sem2.id)
    assert sem_changed_data["question_source_name"] == "期末综合卷"

    # Restore original semester & source so step 7 filter check succeeds
    client.put(
        f"/api/v1/notes/{note_id}",
        data={
            "semester_id": str(auth_headers["semester_id"]),
            "subject_id": str(auth_headers["subject_id"]),
            "question_source_id": str(source.id),
            "sync_base_time": sem_changed_data["updated_at"],
            "force": "true"
        },
        headers=auth_headers["student"]
    )

    # 7. List notes with filters
    response_list = client.get(
        f"/api/v1/notes?subject_id={auth_headers['subject_id']}&question_source_id={source.id}",
        headers=auth_headers["student"]
    )
    assert response_list.status_code == 200
    list_items = response_list.json()["data"]["items"]
    assert len(list_items) == 1

    # 8. Soft Delete Note
    response_delete = client.delete(f"/api/v1/notes/{note_id}", headers=auth_headers["student"])
    assert response_delete.status_code == 200
    
    # Verify indeed soft deleted (not visible in list)
    response_list_empty = client.get("/api/v1/notes", headers=auth_headers["student"])
    assert len(response_list_empty.json()["data"]["items"]) == 0


def test_attachment_roles_and_answer_separation(client, db, auth_headers):
    import json

    # 1. Fetch active attachment roles catalog
    roles_res = client.get("/api/v1/notes/attachment-roles", headers=auth_headers["student"])
    assert roles_res.status_code == 200
    roles = roles_res.json()["data"]["items"]
    assert len(roles) >= 2
    assert [r["sort_order"] for r in roles] == sorted(r["sort_order"] for r in roles)
    default_role = next(r for r in roles if r["is_default"] is True)
    spoiler_role = next(r for r in roles if r["is_spoiler"] is True)

    # Insert an inactive role to verify filtering and rejection
    inactive_role = AttachmentRole(
        id=99,
        code="INACTIVE_TEST",
        name="停用角色",
        short_label="停",
        color_token="muted",
        is_default=False,
        is_spoiler=False,
        sort_order=99,
        is_active=False,
    )
    db.add(inactive_role)
    db.commit()

    roles_res_2 = client.get("/api/v1/notes/attachment-roles", headers=auth_headers["student"])
    assert all(r["id"] != 99 for r in roles_res_2.json()["data"]["items"])

    # 2. Create note with answer_text + explicit mixed roles + omitted role (uses default)
    img_q = io.BytesIO(b"question image")
    img_q.name = "q.png"
    img_a = io.BytesIO(b"answer image")
    img_a.name = "a.png"
    aud_a = io.BytesIO(b"answer audio")
    aud_a.name = "a.mp3"
    vid_a = io.BytesIO(b"answer video")
    vid_a.name = "a.mp4"

    create_res = client.post(
        "/api/v1/notes",
        data={
            "semester_id": str(auth_headers["semester_id"]),
            "subject_id": str(auth_headers["subject_id"]),
            "source_paper_name": "题答分离测试卷",
            "auxiliary_text": "计算 1 + 1 = ?",
            "answer_text": "答案是 2。",
            "difficulty_stars": "3.0",
            "mastery_level": "PARTIAL",
            # First image omits explicit role? Form list passes positional entries; test explicit mixed list:
            "image_role_ids": [str(default_role["id"]), str(spoiler_role["id"])],
            "audio_role_ids": [str(spoiler_role["id"])],
            "video_role_ids": [str(spoiler_role["id"])],
        },
        files=[
            ("images", (img_q.name, img_q, "image/png")),
            ("images", (img_a.name, img_a, "image/png")),
            ("audios", (aud_a.name, aud_a, "audio/mpeg")),
            ("videos", (vid_a.name, vid_a, "video/mp4")),
        ],
        headers=auth_headers["student"],
    )
    assert create_res.status_code == 200
    note_data = create_res.json()["data"]
    assert note_data["auxiliary_text"] == "计算 1 + 1 = ?"
    assert note_data["answer_text"] == "答案是 2。"
    assert len(note_data["attachments"]) == 4

    att_q_img, att_a_img, att_a_aud, att_a_vid = note_data["attachments"]
    assert att_q_img["role_id"] == default_role["id"]
    assert att_q_img["role"]["is_spoiler"] is False
    assert att_a_img["role_id"] == spoiler_role["id"]
    assert att_a_img["role"]["is_spoiler"] is True
    assert att_a_aud["role_id"] == spoiler_role["id"]
    assert att_a_vid["role_id"] == spoiler_role["id"]

    # 3. Create note omitting *_role_ids completely -> falls back to DB default role
    img_default = io.BytesIO(b"default role img")
    img_default.name = "def.png"
    default_res = client.post(
        "/api/v1/notes",
        data={
            "semester_id": str(auth_headers["semester_id"]),
            "subject_id": str(auth_headers["subject_id"]),
            "source_paper_name": "默认角色测试",
            "answer_text": "默认角色测试答案",
            "mastery_level": "CLUELESS",
        },
        files=[("images", (img_default.name, img_default, "image/png"))],
        headers=auth_headers["student"],
    )
    assert default_res.status_code == 200
    assert default_res.json()["data"]["attachments"][0]["role_id"] == default_role["id"]

    # 4. Update attachment role via attachment_metadata and clear answer_text
    meta_json = json.dumps([
        {"id": att_q_img["id"], "role_id": spoiler_role["id"], "sort_order": 0},
        {"id": att_a_aud["id"], "role_id": default_role["id"], "sort_order": 1},
    ])
    update_res = client.put(
        f"/api/v1/notes/{note_data['id']}",
        data={
            "answer_text": "",
            "attachment_metadata": meta_json,
            "sync_base_time": note_data["updated_at"],
        },
        headers=auth_headers["student"],
    )
    assert update_res.status_code == 200
    updated_data = update_res.json()["data"]
    assert updated_data["answer_text"] is None
    by_id = {a["id"]: a for a in updated_data["attachments"]}
    assert by_id[att_q_img["id"]]["role_id"] == spoiler_role["id"]
    assert by_id[att_a_aud["id"]]["role_id"] == default_role["id"]

    # 5. Invalid and inactive role_id rejected with HTTP 400
    bad_img = io.BytesIO(b"bad")
    bad_img.name = "bad.png"
    bad_create = client.post(
        "/api/v1/notes",
        data={
            "semester_id": str(auth_headers["semester_id"]),
            "subject_id": str(auth_headers["subject_id"]),
            "source_paper_name": "非法角色测试",
            "mastery_level": "CLUELESS",
            "image_role_ids": ["9999"],
        },
        files=[("images", (bad_img.name, bad_img, "image/png"))],
        headers=auth_headers["student"],
    )
    assert bad_create.status_code == 400

    inactive_update = client.put(
        f"/api/v1/notes/{note_data['id']}",
        data={
            "attachment_metadata": json.dumps([{"id": att_q_img["id"], "role_id": 99}]),
            "sync_base_time": updated_data["updated_at"],
        },
        headers=auth_headers["student"],
    )
    assert inactive_update.status_code == 400


def test_attachment_auto_ordering_and_role_integrity(client, db, auth_headers):
    import json, os
    from app.core.config import settings

    roles = client.get("/api/v1/notes/attachment-roles", headers=auth_headers["student"]).json()["data"]["items"]
    default_role = next(r for r in roles if r["is_default"] is True)
    spoiler_role = next(r for r in roles if r["is_spoiler"] is True)
    base = {"semester_id": str(auth_headers["semester_id"]), "subject_id": str(auth_headers["subject_id"]), "mastery_level": "CLUELESS"}
    _f = lambda name, mime="image/png": (name, io.BytesIO(b"x"), mime)

    # 1. Pure-text note with 0 attachments is allowed (Scheme A)
    text_res = client.post("/api/v1/notes", data={**base, "source_paper_name": "纯文字", "auxiliary_text": "q?", "answer_text": "a"}, headers=auth_headers["student"])
    assert text_res.status_code == 200 and len(text_res.json()["data"]["attachments"]) == 0

    # 2. Cross-media note (spoiler image + non-spoiler audio) orders question audio first
    cross_res = client.post(
        "/api/v1/notes",
        data={**base, "source_paper_name": "跨媒体", "image_role_ids": [str(spoiler_role["id"])], "audio_role_ids": [str(default_role["id"])]},
        files=[("images", _f("ans.png")), ("audios", _f("q.mp3", "audio/mpeg"))],
        headers=auth_headers["student"],
    )
    assert cross_res.status_code == 200
    assert [a["original_name"] for a in cross_res.json()["data"]["attachments"]] == ["q.mp3", "ans.png"]
    assert [a["sort_order"] for a in cross_res.json()["data"]["attachments"]] == [0, 1]

    # 3. Create [img1(题), img2(答), img3(题)] auto-normalizes to [img1, img3, img2]
    order_res = client.post(
        "/api/v1/notes",
        data={**base, "source_paper_name": "创建排序", "image_role_ids": [str(default_role["id"]), str(spoiler_role["id"]), str(default_role["id"])]},
        files=[("images", _f("img1.png")), ("images", _f("img2.png")), ("images", _f("img3.png"))],
        headers=auth_headers["student"],
    )
    assert order_res.status_code == 200
    assert [a["original_name"] for a in order_res.json()["data"]["attachments"]] == ["img1.png", "img3.png", "img2.png"]
    assert [a["sort_order"] for a in order_res.json()["data"]["attachments"]] == [0, 1, 2]

    # 4. Update middle item of [a1(题), a2(题), a3(题)] to answer -> [a1, a3, a2]
    all_q = client.post(
        "/api/v1/notes", data={**base, "source_paper_name": "编辑重排", "answer_text": "参考答案"},
        files=[("images", _f("a1.png")), ("images", _f("a2.png")), ("images", _f("a3.png"))], headers=auth_headers["student"],
    ).json()["data"]
    a1, a2, a3 = all_q["attachments"]
    reord_res = client.put(
        f"/api/v1/notes/{all_q['id']}",
        data={
            "attachment_metadata": json.dumps([
                {"id": a1["id"], "role_id": default_role["id"], "sort_order": 0},
                {"id": a2["id"], "role_id": spoiler_role["id"], "sort_order": 1},
                {"id": a3["id"], "role_id": default_role["id"], "sort_order": 2},
            ]),
            "sync_base_time": all_q["updated_at"],
        },
        headers=auth_headers["student"],
    )
    assert reord_res.status_code == 200
    reord_data = reord_res.json()["data"]
    assert [a["original_name"] for a in reord_data["attachments"]] == ["a1.png", "a3.png", "a2.png"]
    assert [a["sort_order"] for a in reord_data["attachments"]] == [0, 1, 2]

    # 5. Create spoiler-only blocked; 6. Delete last question blocked + disk intact; 7. Switch last question blocked
    assert client.post(
        "/api/v1/notes", data={**base, "source_paper_name": "仅答案", "image_role_ids": [str(spoiler_role["id"])]},
        files=[("images", _f("only_ans.png"))], headers=auth_headers["student"],
    ).status_code == 400
    assert client.put(
        f"/api/v1/notes/{reord_data['id']}", data={"delete_attachment_ids": [a1["id"], a3["id"]], "sync_base_time": reord_data["updated_at"]},
        headers=auth_headers["student"],
    ).status_code == 400
    assert os.path.exists(os.path.join(settings.UPLOAD_DIR, a1["storage_path"]))
    detail_after = client.get(f"/api/v1/notes/{reord_data['id']}", headers=auth_headers["student"]).json()["data"]
    assert len(detail_after["attachments"]) == 3
    assert client.put(
        f"/api/v1/notes/{reord_data['id']}",
        data={"attachment_metadata": json.dumps([{"id": a1["id"], "role_id": spoiler_role["id"]}, {"id": a3["id"], "role_id": spoiler_role["id"]}]), "sync_base_time": detail_after["updated_at"]},
        headers=auth_headers["student"],
    ).status_code == 400

