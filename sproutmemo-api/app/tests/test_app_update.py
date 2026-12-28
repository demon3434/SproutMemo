import hashlib
import io
import struct
import zipfile
from pathlib import Path

import pytest

from app.core.config import settings
from app.core.security import get_password_hash
from app.models.user import User
from app.services.apk_parser import (
    EXPECTED_PACKAGE_NAME,
    _extract_first_cert_sha256_from_pkcs7,
    parse_and_validate_apk,
    parse_apk_manifest_xml,
)


def _encode_utf8_pool_string(text: str) -> bytes:
    raw = text.encode("utf-8")
    return bytes([len(text), len(raw)]) + raw + b"\x00"


def _encode_utf16_pool_string(text: str) -> bytes:
    raw = text.encode("utf-16le")
    return struct.pack("<H", len(text)) + raw + b"\x00\x00"


def _build_synthetic_axml(
    package_name: str,
    version_code: int,
    version_name: str,
    version_code_major: int = 0,
    use_utf8: bool = True,
) -> bytes:
    strings = ["manifest", "package", "versionCode", "versionName", package_name, version_name]
    res_ids = [0, 0, 0x0101021B, 0x0101021C]
    if version_code_major:
        strings.append("versionCodeMajor")
        res_ids.append(0x01010576)

    encoded = [_encode_utf8_pool_string(s) if use_utf8 else _encode_utf16_pool_string(s) for s in strings]
    offsets = []
    blob = bytearray()
    for item in encoded:
        offsets.append(len(blob))
        blob.extend(item)
    while len(blob) % 4 != 0:
        blob.append(0)

    sp_header_size = 28
    strings_start = sp_header_size + len(strings) * 4
    sp_chunk_size = strings_start + len(blob)
    sp_flags = 0x0100 if use_utf8 else 0
    sp_chunk = (
        struct.pack("<HHIIIIII", 0x0001, sp_header_size, sp_chunk_size, len(strings), 0, sp_flags, strings_start, 0)
        + b"".join(struct.pack("<I", o) for o in offsets)
        + bytes(blob)
    )

    rm_chunk_size = 8 + len(res_ids) * 4
    rm_chunk = struct.pack("<HHI", 0x0180, 8, rm_chunk_size) + b"".join(
        struct.pack("<I", r) for r in res_ids
    )

    attrs = [
        (-1, 1, 4, 8, 0, 0x03, 4),
        (-1, 2, -1, 8, 0, 0x10, version_code & 0xFFFFFFFF),
        (-1, 3, 5, 8, 0, 0x03, 5),
    ]
    if version_code_major:
        attrs.append((-1, 6, -1, 8, 0, 0x10, version_code_major & 0xFFFFFFFF))
    attr_bytes = b"".join(struct.pack("<iiiHBBI", *a) for a in attrs)

    se_ext = struct.pack("<iiHHHHHH", -1, 0, 20, 20, len(attrs), 0, 0, 0)
    se_chunk = (
        struct.pack("<HHIii", 0x0102, 16, 16 + len(se_ext) + len(attr_bytes), 1, -1)
        + se_ext
        + attr_bytes
    )
    body = sp_chunk + rm_chunk + se_chunk
    return struct.pack("<HHI", 0x0003, 8, 8 + len(body)) + body


def _make_apk_bytes(
    package_name: str = EXPECTED_PACKAGE_NAME,
    version_code: int = 2,
    version_name: str = "1.1",
    include_dex: bool = True,
    abis: tuple[str, ...] = ("arm64-v8a",),
    use_utf8: bool = True,
    extra_entries: dict[str, bytes] | None = None,
) -> bytes:
    axml = _build_synthetic_axml(package_name, version_code, version_name, use_utf8=use_utf8)
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("AndroidManifest.xml", axml)
        if include_dex:
            zf.writestr("classes.dex", b"dex\n035\x00" + b"\x00" * 64)
        for abi in abis:
            zf.writestr(f"lib/{abi}/libdummy.so", b"\x7fELF")
        if extra_entries:
            for k, v in extra_entries.items():
                zf.writestr(k, v)
    return buf.getvalue()


@pytest.fixture
def app_update_dir(tmp_path):
    old_dir = settings.APP_RELEASES_DIR
    new_dir = tmp_path / "app_releases"
    settings.APP_RELEASES_DIR = str(new_dir)
    yield new_dir
    settings.APP_RELEASES_DIR = old_dir


@pytest.fixture
def auth_headers(client, db):
    pwd_hash = get_password_hash("secret123")
    admin = User(username="upd_admin", password_hash=pwd_hash, role="ADMIN", nickname="管理员")
    student = User(username="upd_student", password_hash=pwd_hash, role="STUDENT", nickname="学生")
    parent = User(username="upd_parent", password_hash=pwd_hash, role="PARENT", nickname="家长")
    db.add_all([admin, student, parent])
    db.commit()

    def login(username: str) -> dict[str, str]:
        res = client.post("/api/v1/auth/login", json={"username": username, "password": "secret123"})
        assert res.status_code == 200
        return {"Authorization": f"Bearer {res.json()['data']['access_token']}"}

    return {
        "admin": login("upd_admin"),
        "student": login("upd_student"),
        "parent": login("upd_parent"),
    }


def _der_tlv(tag: int, content: bytes) -> bytes:
    n = len(content)
    if n < 0x80:
        return bytes([tag, n]) + content
    ln_bytes = n.to_bytes((n.bit_length() + 7) // 8, "big")
    return bytes([tag, 0x80 | len(ln_bytes)]) + ln_bytes + content


def test_axml_parser_utf8_utf16_and_version_code_major():
    for use_utf8 in (True, False):
        axml = _build_synthetic_axml(EXPECTED_PACKAGE_NAME, 7, "2.3.4", version_code_major=3, use_utf8=use_utf8)
        pkg, vcode, vname = parse_apk_manifest_xml(axml)
        assert pkg == EXPECTED_PACKAGE_NAME
        assert vcode == (3 << 32) | 7
        assert vname == "2.3.4"


def test_pure_stdlib_pkcs7_cert_sha256_extraction():
    fake_cert = _der_tlv(0x30, b"fake-x509-certificate-body")
    signed_data = _der_tlv(
        0x30,
        _der_tlv(0x02, b"\x01")
        + _der_tlv(0x31, b"")
        + _der_tlv(0x30, _der_tlv(0x06, b"\x2a\x86\x48\x86\xf7\x0d\x01\x07\x01"))
        + _der_tlv(0xA0, fake_cert),
    )
    pkcs7 = _der_tlv(0x30, _der_tlv(0x06, b"\x2a\x86\x48\x86\xf7\x0d\x01\x07\x02") + _der_tlv(0xA0, signed_data))
    assert _extract_first_cert_sha256_from_pkcs7(pkcs7) == hashlib.sha256(fake_cert).hexdigest().lower()
    assert _extract_first_cert_sha256_from_pkcs7(b"invalid") == ""


def test_full_upload_range_download_conflict_notes_delete_flow(client, app_update_dir, auth_headers):
    # Empty state
    res = client.get("/api/v1/app-update/latest")
    assert res.status_code == 200
    assert "no-store" in res.headers.get("cache-control", "")
    assert res.json()["data"]["has_release"] is False
    assert client.get("/api/v1/app-update/download").status_code == 404
    empty_html = client.get("/app/download")
    assert empty_html.status_code == 200
    assert "暂未发布" in empty_html.text

    # Auth guard checks
    assert client.get("/api/v1/app-update/admin/current").status_code == 401
    assert client.get("/api/v1/app-update/admin/current", headers=auth_headers["student"]).status_code == 403
    assert client.delete("/api/v1/app-update/admin/current", headers=auth_headers["parent"]).status_code == 403

    # Upload valid v1.1 (Build 2)
    apk_v2 = _make_apk_bytes(version_code=2, version_name="1.1", abis=("arm64-v8a",))
    expected_sha2 = hashlib.sha256(apk_v2).hexdigest().lower()
    up = client.post(
        "/api/v1/app-update/admin/upload",
        headers=auth_headers["admin"],
        files={"file": ("SproutMemo.apk", apk_v2, "application/vnd.android.package-archive")},
        data={"release_notes": "修复同步问题 <script>alert(1)</script>", "allow_downgrade": "false"},
    )
    assert up.status_code == 200
    data = up.json()["data"]
    assert data["has_release"] is True
    assert data["version_code"] == 2
    assert data["version_name"] == "1.1"
    assert data["abi_list"] == ["arm64-v8a"]
    assert data["sha256"] == expected_sha2

    # Landing page escapes HTML
    html_res = client.get("/app/download")
    assert html_res.status_code == 200
    assert "v1.1 · Build 2" in html_res.text
    assert "<script>alert(1)</script>" not in html_res.text
    assert "&lt;script&gt;alert(1)&lt;/script&gt;" in html_res.text

    # Full & Range 206 downloads
    full_dl = client.get("/api/v1/app-update/download")
    assert full_dl.status_code == 200
    assert full_dl.content == apk_v2
    assert full_dl.headers["x-apk-sha256"] == expected_sha2
    assert full_dl.headers["x-apk-version-code"] == "2"
    assert full_dl.headers["x-apk-version-name"] == "1.1"

    partial = client.get("/api/v1/app-update/download", headers={"Range": "bytes=0-15"})
    assert partial.status_code == 206
    assert partial.content == apk_v2[:16]
    assert partial.headers["content-range"] == f"bytes 0-15/{len(apk_v2)}"

    # Reject invalid files without leaving .tmp
    bad_ext = client.post(
        "/api/v1/app-update/admin/upload",
        headers=auth_headers["admin"],
        files={"file": ("bad.zip", apk_v2, "application/zip")},
    )
    assert bad_ext.status_code == 400
    bad_pkg = client.post(
        "/api/v1/app-update/admin/upload",
        headers=auth_headers["admin"],
        files={"file": ("wrong.apk", _make_apk_bytes(package_name="com.example.dinoroar", version_code=9), "application/octet-stream")},
    )
    assert bad_pkg.status_code == 400
    assert "com.example.dinoroar" in bad_pkg.json()["msg"]
    no_dex = client.post(
        "/api/v1/app-update/admin/upload",
        headers=auth_headers["admin"],
        files={"file": ("nodex.apk", _make_apk_bytes(include_dex=False), "application/octet-stream")},
    )
    assert no_dex.status_code == 400
    assert not list(app_update_dir.glob("*.tmp"))

    # HTTP 409 downgrade/same-version structured conflict
    apk_v1 = _make_apk_bytes(version_code=1, version_name="1.0")
    conflict = client.post(
        "/api/v1/app-update/admin/upload",
        headers=auth_headers["admin"],
        files={"file": ("old.apk", apk_v1, "application/octet-stream")},
        data={"allow_downgrade": "false"},
    )
    assert conflict.status_code == 409
    cbody = conflict.json()
    assert cbody["code"] == 409
    assert cbody["data"]["code"] == "VERSION_NOT_HIGHER"
    assert cbody["data"]["current_version_code"] == 2
    assert cbody["data"]["incoming_version_code"] == 1

    # Force downgrade overwrites & cleans old apk
    forced = client.post(
        "/api/v1/app-update/admin/upload",
        headers=auth_headers["admin"],
        files={"file": ("old.apk", apk_v1, "application/octet-stream")},
        data={"release_notes": "回退版本", "allow_downgrade": "true"},
    )
    assert forced.status_code == 200
    assert forced.json()["data"]["version_code"] == 1
    assert len(list(app_update_dir.glob("*.apk"))) == 1

    # Update release notes without re-uploading
    patched = client.patch(
        "/api/v1/app-update/admin/release-notes",
        headers=auth_headers["admin"],
        json={"release_notes": "补充说明"},
    )
    assert patched.status_code == 200
    assert patched.json()["data"]["release_notes"] == "补充说明"
    assert patched.json()["data"]["version_code"] == 1

    # Delete release
    deleted = client.delete("/api/v1/app-update/admin/current", headers=auth_headers["admin"])
    assert deleted.status_code == 200
    assert deleted.json()["data"]["deleted"] is True
    assert client.get("/api/v1/app-update/latest").json()["data"]["has_release"] is False
    assert list(app_update_dir.glob("*.apk")) == []


def test_parse_real_release_apk_if_present():
    repo_root = Path(__file__).resolve().parents[3]
    apk_path = repo_root / "sproutmemo-android" / "app" / "build" / "outputs" / "apk" / "release" / "app-arm64-v8a-release.apk"
    if not apk_path.is_file():
        pytest.skip("Release APK not built yet")
    info = parse_and_validate_apk(apk_path)
    assert info.package_name == EXPECTED_PACKAGE_NAME
    assert info.version_code >= 1
    assert bool(info.version_name)
    assert "arm64-v8a" in info.abi_list
