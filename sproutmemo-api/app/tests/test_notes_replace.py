import io
import json
import os
import re
import uuid
import pytest

from app.core.config import settings
from app.core.security import get_password_hash
from app.models.system import Semester, SemesterSubject, Subject
from app.models.user import Student, User


@pytest.fixture
def student_note_ctx(client, db):
    pwd_hash = get_password_hash("password123")
    student = User(username="student_replace", password_hash=pwd_hash, role="STUDENT")
    db.add(student)
    db.flush()
    db.add(Student(user_id=student.id, enrollment_year=2024, semester_offset=0))

    semester = Semester(name="小二上", is_active=True)
    subject = Subject(subject_name="数学")
    db.add(semester)
    db.add(subject)
    db.flush()
    db.add(SemesterSubject(semester_id=semester.id, subject_id=subject.id, is_active=True))
    db.commit()

    login_res = client.post("/api/v1/auth/login", json={"username": "student_replace", "password": "password123"})
    token = login_res.json()["data"]["access_token"]
    return {
        "headers": {"Authorization": f"Bearer {token}"},
        "semester_id": semester.id,
        "subject_id": subject.id,
    }


def test_replace_note_image_attachments(client, student_note_ctx):
    headers = student_note_ctx["headers"]
    roles = client.get("/api/v1/notes/attachment-roles", headers=headers).json()["data"]["items"]
    default_role = next(r for r in roles if r["is_default"] is True)
    spoiler_role = next(r for r in roles if r["is_spoiler"] is True)

    create_res = client.post(
        "/api/v1/notes",
        data={
            "semester_id": str(student_note_ctx["semester_id"]),
            "subject_id": str(student_note_ctx["subject_id"]),
            "source_paper_name": "图片替换测试卷",
            "mastery_level": "CLUELESS",
            "image_titles": ["原图标题"],
            "image_role_ids": [str(default_role["id"])],
            "audio_titles": ["讲解录音"],
            "audio_role_ids": [str(spoiler_role["id"])],
        },
        files=[
            ("images", ("orig.jpg", io.BytesIO(b"old-image-bytes"), "image/jpeg")),
            ("audios", ("hint.m4a", io.BytesIO(b"old-audio-bytes"), "audio/mp4")),
        ],
        headers=headers,
    )
    assert create_res.status_code == 200
    note_data = create_res.json()["data"]
    img_att = next(a for a in note_data["attachments"] if a["file_type"] == "IMAGE")
    aud_att = next(a for a in note_data["attachments"] if a["file_type"] == "AUDIO")
    old_img_path = os.path.join(settings.UPLOAD_DIR, img_att["storage_path"])
    assert os.path.exists(old_img_path)

    # 1. Valid in-place image replacement preserves ID, title, role_id, sort_order, and cleans old file
    new_bytes = b"edited-cropped-annotated-jpeg-bytes"
    replace_res = client.put(
        f"/api/v1/notes/{note_data['id']}",
        data={
            "sync_base_time": note_data["updated_at"],
            "replace_attachment_ids": [img_att["id"]],
            "attachment_metadata": json.dumps([
                {"id": img_att["id"], "title": "原图标题", "sort_order": 0, "rotation": 90, "role_id": default_role["id"]},
                {"id": aud_att["id"], "title": "讲解录音", "sort_order": 1, "rotation": 0, "role_id": spoiler_role["id"]},
            ]),
        },
        files=[("replace_images", ("edited.jpg", io.BytesIO(new_bytes), "image/jpeg"))],
        headers=headers,
    )
    assert replace_res.status_code == 200
    updated = replace_res.json()["data"]
    new_img_att = next(a for a in updated["attachments"] if a["id"] == img_att["id"])
    assert new_img_att["storage_path"] != img_att["storage_path"]
    assert re.match(r"^\d{4}/\d{2}/\d{2}/[0-9a-f]{32}\.jpg$", new_img_att["storage_path"])
    assert new_img_att["title"] == "原图标题"
    assert new_img_att["role_id"] == default_role["id"]
    assert new_img_att["file_size"] == len(new_bytes)
    new_img_path = os.path.join(settings.UPLOAD_DIR, new_img_att["storage_path"])
    assert os.path.exists(new_img_path)
    with open(new_img_path, "rb") as f:
        assert f.read() == new_bytes
    assert not os.path.exists(old_img_path)

    # 2. Mismatched count -> HTTP 400
    bad_count = client.put(
        f"/api/v1/notes/{note_data['id']}",
        data={"sync_base_time": updated["updated_at"], "replace_attachment_ids": [img_att["id"]]},
        headers=headers,
    )
    assert bad_count.status_code == 400

    # 3. Non-IMAGE attachment -> HTTP 400
    bad_type = client.put(
        f"/api/v1/notes/{note_data['id']}",
        data={"sync_base_time": updated["updated_at"], "replace_attachment_ids": [aud_att["id"]]},
        files=[("replace_images", ("bad.jpg", io.BytesIO(b"x"), "image/jpeg"))],
        headers=headers,
    )
    assert bad_type.status_code == 400

    # 4. Non-existent attachment -> HTTP 404
    bad_missing = client.put(
        f"/api/v1/notes/{note_data['id']}",
        data={"sync_base_time": updated["updated_at"], "replace_attachment_ids": [str(uuid.uuid4())]},
        files=[("replace_images", ("missing.jpg", io.BytesIO(b"x"), "image/jpeg"))],
        headers=headers,
    )
    assert bad_missing.status_code == 404

