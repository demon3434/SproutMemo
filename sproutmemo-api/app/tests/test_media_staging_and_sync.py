import hashlib
import io
import os
import struct
import uuid
import zlib
from datetime import datetime, timedelta, timezone

import pytest

from app.core.config import settings
from app.core.security import get_password_hash
from app.models.note import Attachment, Note
from app.models.sync import StagedMedia
from app.models.system import Semester, SemesterSubject, Subject, SystemUnit
from app.models.user import Student, User
from app.services.chunked_media_service import cleanup_expired_staged_media
from app.services.media_io_utils import apply_mp4_faststart_if_needed, is_mp4_faststart


def _make_png_bytes(color=(30, 144, 255)) -> bytes:
    def _chunk(tag: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    raw_scanline = b"\x00" + bytes(color)
    ihdr = struct.pack(">IIBBBBB", 1, 1, 8, 2, 0, 0, 0)
    idat = zlib.compress(raw_scanline)
    return b"\x89PNG\r\n\x1a\n" + _chunk(b"IHDR", ihdr) + _chunk(b"IDAT", idat) + _chunk(b"IEND", b"")


def _make_box(box_type: bytes, payload: bytes) -> bytes:
    size = 8 + len(payload)
    return struct.pack(">I4s", size, box_type) + payload


@pytest.fixture
def staging_env(client, db, tmp_path, monkeypatch):
    upload_dir = tmp_path / "uploads"
    upload_dir.mkdir(parents=True, exist_ok=True)
    monkeypatch.setattr(settings, "UPLOAD_DIR", str(upload_dir))

    pwd_hash = get_password_hash("pass123456")
    s1 = User(username="student_sync_a", password_hash=pwd_hash, role="STUDENT")
    s2 = User(username="student_sync_b", password_hash=pwd_hash, role="STUDENT")
    db.add_all([s1, s2])
    db.flush()
    db.add_all([
        Student(user_id=s1.id, enrollment_year=2024, semester_offset=0),
        Student(user_id=s2.id, enrollment_year=2024, semester_offset=0),
    ])

    unit = db.query(SystemUnit).filter(SystemUnit.id == 999).first()
    if not unit:
        db.add(SystemUnit(id=999, name="综合单元", unit_type="FALLBACK", sort_order=999))

    sem = Semester(name="小三上", is_active=True)
    sub = Subject(subject_name="英语")
    db.add_all([sem, sub])
    db.flush()
    db.add(SemesterSubject(semester_id=sem.id, subject_id=sub.id, is_active=True))
    db.commit()

    tok_a = client.post("/api/v1/auth/login", json={"username": "student_sync_a", "password": "pass123456"}).json()["data"]["access_token"]
    tok_b = client.post("/api/v1/auth/login", json={"username": "student_sync_b", "password": "pass123456"}).json()["data"]["access_token"]

    return {
        "headers_a": {"Authorization": f"Bearer {tok_a}"},
        "headers_b": {"Authorization": f"Bearer {tok_b}"},
        "student_a_id": s1.id,
        "student_b_id": s2.id,
        "semester_id": str(sem.id),
        "subject_id": str(sub.id),
        "upload_dir": upload_dir,
    }


def test_mp4_faststart_skips_when_moov_before_mdat(tmp_path, monkeypatch):
    fast_mp4 = tmp_path / "fast.mp4"
    slow_mp4 = tmp_path / "slow.mp4"
    fast_mp4.write_bytes(_make_box(b"ftyp", b"isom") + _make_box(b"moov", b"head") + _make_box(b"mdat", b"body"))
    slow_mp4.write_bytes(_make_box(b"ftyp", b"isom") + _make_box(b"mdat", b"body") + _make_box(b"moov", b"head"))

    assert is_mp4_faststart(str(fast_mp4)) is True
    assert is_mp4_faststart(str(slow_mp4)) is False

    calls = []

    def fake_run(cmd, **kwargs):
        calls.append(cmd)
        class _Res:
            returncode = 1
        return _Res()

    monkeypatch.setattr("app.services.media_io_utils.subprocess.run", fake_run)
    apply_mp4_faststart_if_needed(str(fast_mp4))
    assert calls == []

    apply_mp4_faststart_if_needed(str(slow_mp4))
    assert len(calls) == 1
    assert calls[0][0] == "ffmpeg"
    assert "+faststart" in calls[0]


def test_media_upload_dedup_student_isolation_and_clone_survival(client, db, staging_env):
    img_bytes = _make_png_bytes((200, 80, 40))
    img_sha = hashlib.sha256(img_bytes).hexdigest()

    # SHA-256 mismatch rejected with HTTP 400
    bad_up = client.post(
        "/api/v1/media/upload",
        data={"client_media_id": "m-bad", "file_type": "IMAGE", "sha256": "0" * 64},
        files={"file": ("bad.png", io.BytesIO(img_bytes), "image/png")},
        headers=staging_env["headers_a"],
    )
    assert bad_up.status_code == 400

    # Student A uploads image
    up_res = client.post(
        "/api/v1/media/upload",
        data={"client_media_id": "m-a-1", "file_type": "IMAGE", "sha256": img_sha},
        files={"file": ("q1.png", io.BytesIO(img_bytes), "image/png")},
        headers=staging_env["headers_a"],
    )
    assert up_res.status_code == 200
    staged1 = up_res.json()["data"]
    assert staged1["status"] == "STAGED"

    # Cross-student dedup must NOT hit
    chk_b = client.post(
        "/api/v1/media/check",
        json={
            "client_media_id": "m-b-1",
            "sha256": img_sha,
            "file_size": len(img_bytes),
            "file_type": "IMAGE",
            "original_name": "q1.png",
        },
        headers=staging_env["headers_b"],
    )
    assert chk_b.status_code == 200
    assert chk_b.json()["data"]["hit"] is False

    # Commit note 1 for Student A
    commit1 = client.post(
        "/api/v1/notes/commit",
        json={
            "client_request_id": "req-commit-1",
            "semester_id": staging_env["semester_id"],
            "subject_id": staging_env["subject_id"],
            "auxiliary_text": "第一题",
            "answer_text": "A",
            "mastery_level": "CLUELESS",
            "difficulty_stars": 3.0,
            "staged_attachments": [{"staged_media_id": staged1["staged_media_id"], "role_id": 1}],
        },
        headers=staging_env["headers_a"],
    )
    assert commit1.status_code == 200
    note1 = commit1.json()["data"]
    att1_rel = note1["attachments"][0]["storage_path"]

    # Same-student media/check hits Attachment and clones isolated physical copy
    chk_a2 = client.post(
        "/api/v1/media/check",
        json={
            "client_media_id": "m-a-2",
            "sha256": img_sha,
            "file_size": len(img_bytes),
            "file_type": "IMAGE",
            "original_name": "q1_copy.png",
        },
        headers=staging_env["headers_a"],
    )
    assert chk_a2.status_code == 200
    hit_data = chk_a2.json()["data"]
    assert hit_data["hit"] is True
    assert hit_data["storage_path"] != att1_rel

    commit2 = client.post(
        "/api/v1/notes/commit",
        json={
            "client_request_id": "req-commit-2",
            "semester_id": staging_env["semester_id"],
            "subject_id": staging_env["subject_id"],
            "auxiliary_text": "第二题",
            "answer_text": "B",
            "mastery_level": "PARTIAL",
            "difficulty_stars": 2.0,
            "staged_attachments": [{"staged_media_id": hit_data["staged_media_id"], "role_id": 1}],
        },
        headers=staging_env["headers_a"],
    )
    assert commit2.status_code == 200
    att2_rel = commit2.json()["data"]["attachments"][0]["storage_path"]
    assert att2_rel != att1_rel

    # Delete old note physical file -> cloned file on note2 remains intact
    att1_abs = os.path.join(settings.UPLOAD_DIR, att1_rel)
    att2_abs = os.path.join(settings.UPLOAD_DIR, att2_rel)
    if os.path.exists(att1_abs):
        os.remove(att1_abs)
    assert os.path.exists(att2_abs)


def test_chunked_upload_resume_mismatch_and_expiry_cleanup(client, db, staging_env):
    part0 = b"A" * 1024
    part1 = b"B" * 512
    full_bytes = part0 + part1
    full_sha = hashlib.sha256(full_bytes).hexdigest()

    init_res = client.post(
        "/api/v1/media/chunks/init",
        json={
            "client_media_id": "vid-1",
            "sha256": full_sha,
            "file_size": len(full_bytes),
            "file_type": "AUDIO",
            "original_name": "voice.m4a",
            "total_chunks": 2,
        },
        headers=staging_env["headers_a"],
    )
    assert init_res.status_code == 200
    upload_id = init_res.json()["data"]["upload_id"]

    put0 = client.put(
        f"/api/v1/media/chunks/{upload_id}/0",
        files={"file": ("0.part", io.BytesIO(part0), "application/octet-stream")},
        headers=staging_env["headers_a"],
    )
    assert put0.status_code == 200
    assert put0.json()["data"]["received_chunks"] == [0]

    # Resume query reports chunk 0 already present
    resume_res = client.post(
        "/api/v1/media/chunks/init",
        json={
            "client_media_id": "vid-1",
            "sha256": full_sha,
            "file_size": len(full_bytes),
            "file_type": "AUDIO",
            "original_name": "voice.m4a",
            "total_chunks": 2,
        },
        headers=staging_env["headers_a"],
    )
    assert resume_res.json()["data"]["upload_id"] == upload_id
    assert resume_res.json()["data"]["received_chunks"] == [0]

    put1 = client.put(
        f"/api/v1/media/chunks/{upload_id}/1",
        files={"file": ("1.part", io.BytesIO(part1), "application/octet-stream")},
        headers=staging_env["headers_a"],
    )
    assert put1.status_code == 200
    assert sorted(put1.json()["data"]["received_chunks"]) == [0, 1]

    # Wrong SHA-256 on complete -> HTTP 400
    bad_comp = client.post(
        f"/api/v1/media/chunks/{upload_id}/complete",
        json={"sha256": "f" * 64},
        headers=staging_env["headers_a"],
    )
    assert bad_comp.status_code == 400

    # Valid complete succeeds
    ok_comp = client.post(
        f"/api/v1/media/chunks/{upload_id}/complete",
        json={"sha256": full_sha},
        headers=staging_env["headers_a"],
    )
    assert ok_comp.status_code == 200
    comp_data = ok_comp.json()["data"]
    assert comp_data["status"] == "STAGED"
    assert comp_data["sha256"] == full_sha
    assert os.path.exists(os.path.join(settings.UPLOAD_DIR, comp_data["storage_path"]))

    # Expired STAGED cleanup deletes orphan staged file & record
    orphan_rel = "2020/01/01/orphan.bin"
    orphan_abs = os.path.join(settings.UPLOAD_DIR, orphan_rel)
    os.makedirs(os.path.dirname(orphan_abs), exist_ok=True)
    with open(orphan_abs, "wb") as f:
        f.write(b"orphan")
    orphan_row = StagedMedia(
        owner_user_id=staging_env["student_a_id"],
        student_id=staging_env["student_a_id"],
        client_media_id="expired-orphan",
        sha256="1" * 64,
        file_type="AUDIO",
        original_name="old.m4a",
        file_size=6,
        storage_path=orphan_rel,
        status="STAGED",
        expires_at=datetime.now(timezone.utc) - timedelta(days=1),
    )
    db.add(orphan_row)
    db.commit()

    removed = cleanup_expired_staged_media(db)
    assert removed >= 1
    assert not os.path.exists(orphan_abs)
    assert db.query(StagedMedia).filter(StagedMedia.client_media_id == "expired-orphan").first() is None
    assert os.path.exists(os.path.join(settings.UPLOAD_DIR, comp_data["storage_path"]))


def test_commit_atomicity_rollback_conflict_rotate_delete_and_legacy_idempotency(client, db, staging_env):
    img_bytes = _make_png_bytes((20, 120, 90))
    up_res = client.post(
        "/api/v1/media/upload",
        data={"client_media_id": "m-atom-1", "file_type": "IMAGE"},
        files={"file": ("atom.png", io.BytesIO(img_bytes), "image/png")},
        headers=staging_env["headers_a"],
    )
    staged_id = up_res.json()["data"]["staged_media_id"]

    # Missing answer (no text & no ANSWER attachment) -> 400 rollback preserves STAGED status
    bad_commit = client.post(
        "/api/v1/notes/commit",
        json={
            "client_request_id": "req-fail-then-fix",
            "semester_id": staging_env["semester_id"],
            "subject_id": staging_env["subject_id"],
            "auxiliary_text": "仅有题干无答案",
            "mastery_level": "CLUELESS",
            "difficulty_stars": 2.0,
            "staged_attachments": [{"staged_media_id": staged_id, "role_id": 1}],
        },
        headers=staging_env["headers_a"],
    )
    assert bad_commit.status_code == 400
    staged_row = db.query(StagedMedia).filter(StagedMedia.id == uuid.UUID(staged_id)).first()
    assert staged_row is not None and staged_row.status == "STAGED"

    # Re-commit with valid answer -> 200 & duplicate replay returns same note id without duplicate row
    payload = {
        "client_request_id": "req-atom-create",
        "semester_id": staging_env["semester_id"],
        "subject_id": staging_env["subject_id"],
        "auxiliary_text": "题干",
        "answer_text": "答案",
        "mastery_level": "CLUELESS",
        "difficulty_stars": 3.0,
        "staged_attachments": [{"staged_media_id": staged_id, "role_id": 1}],
    }
    res1 = client.post("/api/v1/notes/commit", json=payload, headers=staging_env["headers_a"])
    res2 = client.post("/api/v1/notes/commit", json=payload, headers=staging_env["headers_a"])
    assert res1.status_code == 200 and res2.status_code == 200
    note_data = res1.json()["data"]
    assert res2.json()["data"]["id"] == note_data["id"]
    note_id = note_data["id"]
    att_id = note_data["attachments"][0]["id"]

    # Quick field update via /commit + 409 lock check + force=True
    patch_res = client.put(
        f"/api/v1/notes/{note_id}/commit",
        json={
            "client_request_id": "req-patch-1",
            "sync_base_time": note_data["updated_at"],
            "difficulty_stars": 4.5,
            "mastery_level": "MASTERED",
            "exclude_from_review": True,
        },
        headers=staging_env["headers_a"],
    )
    assert patch_res.status_code == 200
    patched = patch_res.json()["data"]
    assert patched["mastery_level"] == "MASTERED"
    assert patched["exclude_from_review"] is True

    conflict_res = client.put(
        f"/api/v1/notes/{note_id}/commit",
        json={
            "client_request_id": "req-stale-conflict",
            "sync_base_time": "2020-01-01T00:00:00+00:00",
            "difficulty_stars": 1.0,
        },
        headers=staging_env["headers_a"],
    )
    assert conflict_res.status_code == 409

    force_res = client.put(
        f"/api/v1/notes/{note_id}/commit",
        json={
            "client_request_id": "req-force-overwrite",
            "sync_base_time": "2020-01-01T00:00:00+00:00",
            "force": True,
            "difficulty_stars": 1.5,
        },
        headers=staging_env["headers_a"],
    )
    assert force_res.status_code == 200
    assert force_res.json()["data"]["difficulty_stars"] == 1.5

    # Rotate attachment with idempotency key does NOT rotate twice on replay
    rot_headers = {**staging_env["headers_a"], "X-Idempotency-Key": "req-rot-1"}
    rot1 = client.post(f"/api/v1/notes/{note_id}/attachments/{att_id}/rotate", json={"angle": 90}, headers=rot_headers)
    rot2 = client.post(f"/api/v1/notes/{note_id}/attachments/{att_id}/rotate", json={"angle": 90}, headers=rot_headers)
    assert rot1.status_code == 200 and rot2.status_code == 200
    assert rot1.json()["data"]["attachments"][0]["storage_path"] == rot2.json()["data"]["attachments"][0]["storage_path"]

    # Delete with idempotency key
    del_headers = {**staging_env["headers_a"], "X-Idempotency-Key": "req-del-1"}
    del1 = client.delete(f"/api/v1/notes/{note_id}", headers=del_headers)
    del2 = client.delete(f"/api/v1/notes/{note_id}", headers=del_headers)
    assert del1.status_code == 200 and del2.status_code == 200

    # Legacy Multipart endpoint still works + honors client_request_id
    legacy_form = {
        "semester_id": staging_env["semester_id"],
        "subject_id": staging_env["subject_id"],
        "auxiliary_text": "旧版表单题干",
        "answer_text": "旧版答案",
        "mastery_level": "PARTIAL",
        "difficulty_stars": "2.5",
        "client_request_id": "legacy-multi-1",
    }
    leg1 = client.post(
        "/api/v1/notes",
        data=legacy_form,
        files=[("images", ("legacy.png", io.BytesIO(img_bytes), "image/png"))],
        headers=staging_env["headers_a"],
    )
    leg2 = client.post(
        "/api/v1/notes",
        data=legacy_form,
        files=[("images", ("legacy.png", io.BytesIO(img_bytes), "image/png"))],
        headers=staging_env["headers_a"],
    )
    assert leg1.status_code == 200 and leg2.status_code == 200
    assert leg1.json()["data"]["id"] == leg2.json()["data"]["id"]


def test_client_media_id_length_validation_parity(client, staging_env):
    img_bytes = _make_png_bytes((50, 100, 150))
    img_sha = hashlib.sha256(img_bytes).hexdigest()
    id_36 = str(uuid.uuid4())
    id_64 = "a" * 64
    id_65 = "b" * 65

    # Single upload rejects empty and > 64-char client_media_id with HTTP 400
    for bad_id in ("", id_65):
        res = client.post(
            "/api/v1/media/upload",
            data={"client_media_id": bad_id, "file_type": "IMAGE", "sha256": img_sha},
            files={"file": ("v.png", io.BytesIO(img_bytes), "image/png")},
            headers=staging_env["headers_a"],
        )
        assert res.status_code == 400, f"expected 400 for len={len(bad_id)}, got {res.status_code}: {res.text}"

    # Single upload accepts 36-char UUID and 64-char identifier
    for good_id in (id_36, id_64):
        res = client.post(
            "/api/v1/media/upload",
            data={"client_media_id": good_id, "file_type": "IMAGE", "sha256": img_sha},
            files={"file": ("v.png", io.BytesIO(img_bytes), "image/png")},
            headers=staging_env["headers_a"],
        )
        assert res.status_code == 200, f"expected 200 for len={len(good_id)}, got {res.status_code}: {res.text}"

    # /media/check and /media/chunks/init match the same 1..64 contract
    for endpoint, extra in (
        ("/api/v1/media/check", {}),
        ("/api/v1/media/chunks/init", {"total_chunks": 1}),
    ):
        bad = client.post(
            endpoint,
            json={
                "client_media_id": id_65,
                "sha256": img_sha,
                "file_size": len(img_bytes),
                "file_type": "IMAGE",
                "original_name": "v.png",
                **extra,
            },
            headers=staging_env["headers_a"],
        )
        assert bad.status_code == 400

        for good_id in (id_36, id_64):
            ok_res = client.post(
                endpoint,
                json={
                    "client_media_id": good_id,
                    "sha256": img_sha,
                    "file_size": len(img_bytes),
                    "file_type": "IMAGE",
                    "original_name": "v.png",
                    **extra,
                },
                headers=staging_env["headers_a"],
            )
            assert ok_res.status_code == 200
