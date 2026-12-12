import io
import zipfile
import pytest

from app.core.config import settings
from app.core.security import get_password_hash
from app.models.user import User
from app.services.stt_model_catalog import compute_sha256_cached, invalidate_sha256_cache
from app.services.stt_model_store import validate_and_normalize_model_dict


def _make_valid_zip_bytes(onnx_size: int = 1200 * 1024, nested: bool = False) -> bytes:
    buf = io.BytesIO()
    prefix = "subdir/" if nested else ""
    with zipfile.ZipFile(buf, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr(f"{prefix}model.int8.onnx", b"x" * onnx_size)
        zf.writestr(f"{prefix}tokens.txt", "a 0\nb 1\n" * 100)
    return buf.getvalue()


@pytest.fixture
def stt_auth_headers(client, db):
    pwd_hash = get_password_hash("secret123")
    admin = User(username="stt_admin", password_hash=pwd_hash, role="ADMIN", nickname="管理员")
    student = User(username="stt_student", password_hash=pwd_hash, role="STUDENT", nickname="学生")
    parent = User(username="stt_parent", password_hash=pwd_hash, role="PARENT", nickname="家长")
    db.add_all([admin, student, parent])
    db.commit()

    def login(u: str) -> dict[str, str]:
        res = client.post("/api/v1/auth/login", json={"username": u, "password": "secret123"})
        assert res.status_code == 200
        return {"Authorization": f"Bearer {res.json()['data']['access_token']}"}

    return {
        "admin": login("stt_admin"),
        "student": login("stt_student"),
        "parent": login("stt_parent"),
    }


@pytest.fixture
def temp_stt_dir(tmp_path):
    old_dir = settings.STT_MODELS_DIR
    new_dir = str(tmp_path / "stt_models")
    settings.STT_MODELS_DIR = new_dir
    invalidate_sha256_cache()
    yield tmp_path / "stt_models"
    settings.STT_MODELS_DIR = old_dir
    invalidate_sha256_cache()


def test_validate_model_dict_rules():
    valid = validate_and_normalize_model_dict(
        {
            "id": "Whisper_Tiny_ZH",
            "name": "Whisper Tiny 中文",
            "engine_type": "offline_whisper",
            "required_files": ["encoder.int8.onnx", "decoder.int8.onnx", "tokens.txt"],
            "file_mirror_bases": ["https://hf-mirror.com/demo/resolve/main/"],
        }
    )
    assert valid["id"] == "whisper_tiny_zh"
    assert valid["file_mirror_bases"] == ["https://hf-mirror.com/demo/resolve/main"]

    with pytest.raises(ValueError):
        validate_and_normalize_model_dict({"id": "../bad", "name": "bad", "engine_type": "offline_sensevoice"})
    with pytest.raises(ValueError):
        validate_and_normalize_model_dict({"id": "valid_id", "name": "bad", "engine_type": "unknown_engine"})
    with pytest.raises(ValueError):
        validate_and_normalize_model_dict(
            {
                "id": "valid_id",
                "name": "no tokens",
                "engine_type": "offline_sensevoice",
                "required_files": ["model.int8.onnx"],
            }
        )
    with pytest.raises(ValueError):
        validate_and_normalize_model_dict(
            {
                "id": "valid_id",
                "name": "bad url",
                "engine_type": "offline_sensevoice",
                "file_mirror_bases": ["ftp://example.com/a"],
            }
        )


def test_sha256_cache_computes_and_invalidates(tmp_path):
    sample = tmp_path / "sample.zip"
    sample.write_bytes(b"hello-sproutmemo")
    digest1 = compute_sha256_cached(sample)
    assert len(digest1) == 64
    assert compute_sha256_cached(sample) == digest1
    invalidate_sha256_cache(sample)
    sample.write_bytes(b"hello-sproutmemo-v2")
    digest2 = compute_sha256_cached(sample)
    assert digest2 != digest1


def test_status_and_role_permissions(client, stt_auth_headers, temp_stt_dir):
    # Student can read /status
    res = client.get("/api/v1/stt/status", headers=stt_auth_headers["student"])
    assert res.status_code == 200
    payload = res.json()["data"]
    assert payload["server_stt"] == {"enabled": False, "online": False}
    ids = [m["id"] for m in payload["models"]]
    assert "sensevoice_small_int8" in ids
    assert "paraformer_zh_small_int8" in ids

    # Non-admin blocked from admin endpoints with 403
    for role in ("student", "parent"):
        r_admin = client.get("/api/v1/stt/admin/models", headers=stt_auth_headers[role])
        assert r_admin.status_code == 403
        r_del = client.delete(
            "/api/v1/stt/admin/models/paraformer_zh_small_int8/cache",
            headers=stt_auth_headers[role],
        )
        assert r_del.status_code == 403


def test_uncached_download_503_and_upload_stream_download(client, stt_auth_headers, temp_stt_dir):
    # Create a custom small-threshold model for fast unit test upload
    create_res = client.post(
        "/api/v1/stt/admin/models?auto_download=false",
        json={
            "id": "mini_test_model",
            "name": "Mini Test Model",
            "engine_type": "offline_paraformer",
            "approx_size_mb": 2,
            "min_total_onnx_bytes": 1024 * 1024,
            "required_files": ["model.int8.onnx", "tokens.txt"],
        },
        headers=stt_auth_headers["admin"],
    )
    assert create_res.status_code == 200

    # Uncached download -> 503
    dl_missing = client.get("/api/v1/stt/models/mini_test_model/download", headers=stt_auth_headers["student"])
    assert dl_missing.status_code == 503

    # Unknown model -> 404
    dl_unknown = client.get("/api/v1/stt/models/nonexistent/download", headers=stt_auth_headers["student"])
    assert dl_unknown.status_code == 404

    # Zip Slip rejection
    evil_buf = io.BytesIO()
    with zipfile.ZipFile(evil_buf, "w") as zf:
        zf.writestr("../../evil.onnx", b"x" * (1100 * 1024))
        zf.writestr("tokens.txt", "a 0\n" * 100)
    evil_res = client.post(
        "/api/v1/stt/admin/models/mini_test_model/upload",
        files={"file": ("evil.zip", evil_buf.getvalue(), "application/zip")},
        headers=stt_auth_headers["admin"],
    )
    assert evil_res.status_code == 400
    assert "路径" in evil_res.json()["msg"]

    # Valid nested ZIP upload succeeds and flattens
    zip_bytes = _make_valid_zip_bytes(onnx_size=1200 * 1024, nested=True)
    up_res = client.post(
        "/api/v1/stt/admin/models/mini_test_model/upload",
        files={"file": ("mini_test_model.zip", zip_bytes, "application/zip")},
        headers=stt_auth_headers["admin"],
    )
    assert up_res.status_code == 200
    expected_sha = up_res.json()["data"]["sha256"]

    # Student streaming download succeeds with headers
    dl_res = client.get("/api/v1/stt/models/mini_test_model/download", headers=stt_auth_headers["student"])
    assert dl_res.status_code == 200
    assert dl_res.headers["X-Model-Id"] == "mini_test_model"
    assert dl_res.headers["X-Model-Sha256"] == expected_sha
    assert int(dl_res.headers["Content-Length"]) == len(dl_res.content)

    # Clear cache removes file and returns to 503
    clear_res = client.delete(
        "/api/v1/stt/admin/models/mini_test_model/cache",
        headers=stt_auth_headers["admin"],
    )
    assert clear_res.status_code == 200
    assert clear_res.json()["data"]["cleared"] is True
    dl_after_clear = client.get("/api/v1/stt/models/mini_test_model/download", headers=stt_auth_headers["student"])
    assert dl_after_clear.status_code == 503


def test_sync_and_admin_crud_reset(client, stt_auth_headers, temp_stt_dir, monkeypatch):
    import app.api.v1.stt as stt_router_mod

    called = {"count": 0}

    def fake_trigger(**kwargs):
        called["count"] += 1
        return True

    monkeypatch.setattr(stt_router_mod, "trigger_stt_models_sync", fake_trigger)

    sync_res = client.post("/api/v1/stt/models/sync", headers=stt_auth_headers["student"])
    assert sync_res.status_code == 200
    assert sync_res.json()["data"]["triggered"] is True
    assert called["count"] == 1

    # Update & delete model
    create_res = client.post(
        "/api/v1/stt/admin/models?auto_download=false",
        json={"id": "custom_one", "name": "Custom One", "engine_type": "offline_sensevoice"},
        headers=stt_auth_headers["admin"],
    )
    assert create_res.status_code == 200

    upd_res = client.put(
        "/api/v1/stt/admin/models/custom_one?redownload=false",
        json={"name": "Custom One Updated", "engine_type": "offline_sensevoice"},
        headers=stt_auth_headers["admin"],
    )
    assert upd_res.status_code == 200
    assert upd_res.json()["data"]["model"]["name"] == "Custom One Updated"

    del_res = client.delete("/api/v1/stt/admin/models/custom_one", headers=stt_auth_headers["admin"])
    assert del_res.status_code == 200

    reset_res = client.post("/api/v1/stt/admin/models/reset-defaults", headers=stt_auth_headers["admin"])
    assert reset_res.status_code == 200
    assert reset_res.json()["data"]["count"] == 2


def test_default_sources_use_public_domestic_mirrors_without_dinoroar(client, stt_auth_headers):
    res = client.get("/api/v1/stt/admin/models", headers=stt_auth_headers["admin"])
    assert res.status_code == 200
    data = res.json()["data"]

    manifest_urls = data["manifest_urls"]
    assert manifest_urls
    assert all("dinoroar" not in u.lower() for u in manifest_urls)
    assert any("demon3434/SproutMemo" in u for u in manifest_urls)

    by_id = {item["id"]: item for item in data["models"]}
    sensevoice_urls = " ".join(
        by_id["sensevoice_small_int8"]["file_mirror_bases"]
        + by_id["sensevoice_small_int8"]["fallback_tar_bz2_urls"]
    )
    paraformer_urls = " ".join(
        by_id["paraformer_zh_small_int8"]["file_mirror_bases"]
        + by_id["paraformer_zh_small_int8"]["fallback_tar_bz2_urls"]
    )
    for host in ("modelscope.cn", "hf-mirror.com", "gh-proxy.com"):
        assert host in sensevoice_urls
        assert host in paraformer_urls

