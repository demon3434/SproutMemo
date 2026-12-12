"""服务器实例指纹（server_id）、JWT iss 跨服防穿透与用户偏好云端存储测试。"""

import uuid
from datetime import datetime, timedelta, timezone

import jwt

from app.core.auth_utils import create_access_token, create_refresh_token, decode_token
from app.core.config import settings
from app.core.exceptions import AuthException
from app.models.system import RefreshToken
from app.services.server_identity import (
    SERVER_ID_FILENAME,
    get_server_id,
    invalidate_server_id_cache,
)


def test_server_id_persists_and_env_overrides(tmp_path, monkeypatch):
    data_dir = tmp_path / "server_data"
    monkeypatch.setattr(settings, "DATA_DIR", str(data_dir))
    monkeypatch.setattr(settings, "SERVER_INSTANCE_ID", "")
    invalidate_server_id_cache()

    try:
        first_id = get_server_id()
        id_file = data_dir / SERVER_ID_FILENAME
        assert id_file.is_file()
        assert id_file.read_text(encoding="utf-8").strip() == first_id

        # Clearing memory cache still reads the same persisted UUID
        invalidate_server_id_cache()
        assert get_server_id() == first_id

        # Different DATA_DIR yields distinct identity
        other_dir = tmp_path / "other_server_data"
        monkeypatch.setattr(settings, "DATA_DIR", str(other_dir))
        invalidate_server_id_cache()
        other_id = get_server_id()
        assert other_id != first_id

        # Explicit SERVER_INSTANCE_ID env takes precedence
        monkeypatch.setattr(settings, "SERVER_INSTANCE_ID", "prod-194-custom")
        assert get_server_id() == "prod-194-custom"
    finally:
        invalidate_server_id_cache()


def test_jwt_issuer_blocks_cross_server_tokens_and_allows_legacy(client, tmp_path, monkeypatch):
    reg_data = {
        "username": "iss_student",
        "password": "password123",
        "role": "STUDENT",
        "enrollment_year": 2024,
    }
    res_reg = client.post("/api/v1/auth/register", json=reg_data)
    assert res_reg.status_code == 200
    user_id = uuid.UUID(res_reg.json()["data"]["id"])

    monkeypatch.setattr(settings, "DATA_DIR", str(tmp_path / "srv_a"))
    monkeypatch.setattr(settings, "SERVER_INSTANCE_ID", "server-a-uuid")
    invalidate_server_id_cache()

    try:
        login_res = client.post(
            "/api/v1/auth/login",
            json={"username": "iss_student", "password": "password123"},
        )
        assert login_res.status_code == 200
        tokens = login_res.json()["data"]
        access_a = tokens["access_token"]
        refresh_a = tokens["refresh_token"]

        # Decode on server A succeeds
        assert decode_token(access_a, "access")["iss"] == "server-a-uuid"
        assert decode_token(refresh_a, "refresh")["iss"] == "server-a-uuid"

        # Switch to server B with identical SECRET_KEY and identical DB user UUID
        monkeypatch.setattr(settings, "SERVER_INSTANCE_ID", "server-b-uuid")
        invalidate_server_id_cache()

        me_res = client.get("/api/v1/auth/me", headers={"Authorization": f"Bearer {access_a}"})
        assert me_res.status_code == 401

        refresh_res = client.post("/api/v1/auth/refresh", json={"refresh_token": refresh_a})
        assert refresh_res.status_code == 401

        # Legacy token without iss remains accepted during rolling upgrade
        exp = int((datetime.now(timezone.utc) + timedelta(minutes=30)).timestamp())
        legacy_access = jwt.encode(
            {
                "sub": str(user_id),
                "username": "iss_student",
                "role": "STUDENT",
                "exp": exp,
                "type": "access",
            },
            settings.SECRET_KEY,
            algorithm=settings.ALGORITHM,
        )
        legacy_me_res = client.get(
            "/api/v1/auth/me",
            headers={"Authorization": f"Bearer {legacy_access}"},
        )
        assert legacy_me_res.status_code == 200
    finally:
        invalidate_server_id_cache()


def test_create_tokens_and_cross_server_decode_exception(tmp_path, monkeypatch):
    monkeypatch.setattr(settings, "DATA_DIR", str(tmp_path / "srv_unit"))
    monkeypatch.setattr(settings, "SERVER_INSTANCE_ID", "unit-srv-1")
    invalidate_server_id_cache()
    try:
        uid = uuid.uuid4()
        tid = uuid.uuid4()
        acc = create_access_token(uid, "u1", "STUDENT")
        ref = create_refresh_token(uid, tid)

        monkeypatch.setattr(settings, "SERVER_INSTANCE_ID", "unit-srv-2")
        invalidate_server_id_cache()

        for tok, typ in [(acc, "access"), (ref, "refresh")]:
            try:
                decode_token(tok, typ)
                assert False, f"Expected AuthException for {typ}"
            except AuthException as exc:
                assert exc.code == 401
    finally:
        invalidate_server_id_cache()


def test_user_preferences_persist_across_login_me_and_refresh(client):
    reg = client.post(
        "/api/v1/auth/register",
        json={
            "username": "pref_student",
            "password": "password123",
            "role": "STUDENT",
            "enrollment_year": 2024,
        },
    )
    assert reg.status_code == 200
    assert reg.json()["data"]["theme_id"] == 18
    assert reg.json()["data"]["video_quality"] == "720p"

    login1 = client.post(
        "/api/v1/auth/login",
        json={"username": "pref_student", "password": "password123"},
    )
    assert login1.status_code == 200
    data1 = login1.json()["data"]
    assert data1["user"]["theme_id"] == 18
    assert data1["user"]["video_quality"] == "720p"
    token = data1["access_token"]
    refresh_tok = data1["refresh_token"]
    headers = {"Authorization": f"Bearer {token}"}

    # Reject invalid video_quality
    bad_update = client.put(
        "/api/v1/auth/profile",
        headers=headers,
        json={"video_quality": "4k"},
    )
    assert bad_update.status_code == 400

    # Valid update persists
    ok_update = client.put(
        "/api/v1/auth/profile",
        headers=headers,
        json={"theme_id": 22, "video_quality": "1080P"},
    )
    assert ok_update.status_code == 200
    updated_user = ok_update.json()["data"]
    assert updated_user["theme_id"] == 22
    assert updated_user["video_quality"] == "1080p"

    # /auth/me reflects persisted preferences
    me_res = client.get("/api/v1/auth/me", headers=headers)
    assert me_res.status_code == 200
    assert me_res.json()["data"]["theme_id"] == 22
    assert me_res.json()["data"]["video_quality"] == "1080p"

    # /auth/refresh reflects persisted preferences
    ref_res = client.post("/api/v1/auth/refresh", json={"refresh_token": refresh_tok})
    assert ref_res.status_code == 200
    assert ref_res.json()["data"]["user"]["theme_id"] == 22
    assert ref_res.json()["data"]["user"]["video_quality"] == "1080p"

    # Fresh login reflects persisted preferences
    login2 = client.post(
        "/api/v1/auth/login",
        json={"username": "pref_student", "password": "password123"},
    )
    assert login2.status_code == 200
    assert login2.json()["data"]["user"]["theme_id"] == 22
    assert login2.json()["data"]["user"]["video_quality"] == "1080p"


def test_refresh_token_fits_db_column_length(client, tmp_path, monkeypatch):
    """Ensure iss-bearing refresh tokens stay strictly within PostgreSQL VARCHAR limit."""
    col_length = RefreshToken.__table__.c.token.type.length
    assert col_length is not None and col_length >= 1024

    reg = client.post(
        "/api/v1/auth/register",
        json={
            "username": "len_check_student",
            "password": "password123",
            "role": "STUDENT",
            "enrollment_year": 2024,
        },
    )
    assert reg.status_code == 200

    try:
        # 1. Production-style auto-generated UUIDv4 server_id
        monkeypatch.setattr(settings, "DATA_DIR", str(tmp_path / "srv_uuid"))
        monkeypatch.setattr(settings, "SERVER_INSTANCE_ID", "")
        invalidate_server_id_cache()

        login_uuid = client.post(
            "/api/v1/auth/login",
            json={"username": "len_check_student", "password": "password123"},
        )
        assert login_uuid.status_code == 200
        tok_uuid = login_uuid.json()["data"]["refresh_token"]
        assert len(tok_uuid) > 255
        assert len(tok_uuid) <= col_length

        refresh_uuid = client.post("/api/v1/auth/refresh", json={"refresh_token": tok_uuid})
        assert refresh_uuid.status_code == 200
        rotated_uuid = refresh_uuid.json()["data"]["refresh_token"]
        assert len(rotated_uuid) > 255
        assert len(rotated_uuid) <= col_length

        # 2. Long custom SERVER_INSTANCE_ID
        monkeypatch.setattr(
            settings,
            "SERVER_INSTANCE_ID",
            "prod-wankeyun-custom-server-instance-identifier-001",
        )
        invalidate_server_id_cache()

        login_custom = client.post(
            "/api/v1/auth/login",
            json={"username": "len_check_student", "password": "password123"},
        )
        assert login_custom.status_code == 200
        tok_custom = login_custom.json()["data"]["refresh_token"]
        assert len(tok_custom) > 255
        assert len(tok_custom) <= col_length

        refresh_custom = client.post("/api/v1/auth/refresh", json={"refresh_token": tok_custom})
        assert refresh_custom.status_code == 200
        rotated_custom = refresh_custom.json()["data"]["refresh_token"]
        assert len(rotated_custom) > 255
        assert len(rotated_custom) <= col_length
    finally:
        invalidate_server_id_cache()


