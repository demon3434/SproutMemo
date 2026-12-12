from pathlib import Path
from typing import Any, Optional

from fastapi import APIRouter, Body, Depends, File, HTTPException, Query, UploadFile, status
from fastapi.responses import StreamingResponse
from pydantic import BaseModel, Field
from sqlalchemy.orm import Session

from app.core.deps import get_current_user, require_admin
from app.core.response import ok
from app.db.session import get_db
from app.models.user import User
from app.services.stt_manifest_service import apply_manifest_updates, check_remote_manifest
from app.services.stt_model_bootstrap import (
    delete_model_cache,
    get_bootstrap_runtime_states,
    install_uploaded_model_zip,
    trigger_stt_models_sync,
)
from app.services.stt_model_catalog import (
    build_admin_model_catalog_items,
    build_model_catalog_items,
    compute_sha256_cached,
    resolve_model_archive,
)
from app.services.stt_model_store import (
    SUPPORTED_ENGINE_TYPES,
    delete_model_config,
    get_manifest_urls,
    get_model_config,
    list_model_configs,
    reset_default_model_configs,
    set_manifest_urls,
    upsert_model_config,
)

router = APIRouter(prefix="/stt", tags=["STT"])

_DOWNLOAD_CHUNK_SIZE = 256 * 1024


class ManifestUrlsPayload(BaseModel):
    manifest_urls: list[str] = Field(..., min_length=1)


class ManifestCheckPayload(BaseModel):
    custom_url: Optional[str] = None


class ManifestApplyPayload(BaseModel):
    models: list[dict[str, Any]] = Field(..., min_length=1)
    trigger_download: bool = True


def _iter_archive_chunks(path: Path, chunk_size: int = _DOWNLOAD_CHUNK_SIZE):
    with path.open("rb") as fp:
        while chunk := fp.read(chunk_size):
            yield chunk


@router.get("/status")
async def get_stt_status(
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """Return on-device STT model catalog and server cache status (no server inference container)."""
    runtime_states = get_bootstrap_runtime_states()
    return ok(
        {
            "server_stt": {"enabled": False, "online": False},
            "models": build_model_catalog_items(db=db, runtime_states=runtime_states),
        }
    )


@router.post("/models/sync")
async def sync_stt_models(
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """Trigger background caching of missing on-device STT model archives."""
    entries = list_model_configs(db=db)
    started = trigger_stt_models_sync(entries_override=entries)
    msg = (
        "已在后台启动端侧语音模型缓存任务"
        if started
        else "后台模型同步任务正在运行中，请稍候刷新状态"
    )
    return ok({"triggered": started, "message": msg}, msg=msg)


@router.get("/models/{model_id}/download")
async def download_stt_model(
    model_id: str,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """Stream ready on-device STT .zip archive to authenticated client with SHA256 header."""
    resolved = resolve_model_archive(model_id, db=db)
    if resolved is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail=f"未知的离线语音模型标识: {model_id}",
        )

    spec, archive_path = resolved
    if not archive_path.is_file():
        rt = get_bootstrap_runtime_states().get(model_id, {})
        rt_status = rt.get("status", "missing")
        if rt_status == "downloading":
            pct = rt.get("progress", 0)
            detail = f"服务器正在后台从镜像站缓存 {spec.name} ({pct}%)，请稍候再试"
        elif rt_status == "failed":
            err = rt.get("error", "网络异常")
            detail = f"服务器拉取模型失败（{err}），可在后台管理重试或手动上传 ZIP"
        else:
            detail = f"服务端尚未缓存模型文件 ({archive_path.name})，请触发同步或由管理员在后台上传"
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail=detail,
        )

    file_size = archive_path.stat().st_size
    sha256 = compute_sha256_cached(archive_path)
    headers = {
        "Content-Length": str(file_size),
        "Content-Disposition": f'attachment; filename="{archive_path.name}"',
        "X-Model-Id": spec.id,
        "X-Model-Sha256": sha256,
    }
    return StreamingResponse(
        _iter_archive_chunks(archive_path),
        media_type="application/zip",
        headers=headers,
    )


@router.get("/admin/models")
async def admin_list_stt_models(
    db: Session = Depends(get_db),
    admin_user: User = Depends(require_admin),
):
    """Admin: list full STT model configurations, runtime cache states, and manifest URLs."""
    runtime_states = get_bootstrap_runtime_states()
    return ok(
        {
            "models": build_admin_model_catalog_items(db=db, runtime_states=runtime_states),
            "manifest_urls": get_manifest_urls(db=db),
            "supported_engine_types": list(SUPPORTED_ENGINE_TYPES),
        }
    )


@router.post("/admin/models")
async def admin_create_stt_model(
    payload: dict[str, Any] = Body(...),
    auto_download: bool = Query(True),
    db: Session = Depends(get_db),
    admin_user: User = Depends(require_admin),
):
    """Admin: create a new on-device STT model configuration."""
    try:
        entry = upsert_model_config(payload, is_create=True, db=db)
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc))

    triggered = False
    if auto_download and (entry.file_mirror_bases or entry.fallback_tar_bz2_urls):
        triggered = trigger_stt_models_sync(
            model_ids=[entry.id], force=True, entries_override=[entry]
        )

    msg = f"模型 {entry.name} 已保存" + ("并开始后台拉取" if triggered else "")
    return ok({"model": entry.to_dict(), "download_triggered": triggered, "message": msg}, msg=msg)


@router.put("/admin/models/{model_id}")
async def admin_update_stt_model(
    model_id: str,
    payload: dict[str, Any] = Body(...),
    redownload: bool = Query(False),
    db: Session = Depends(get_db),
    admin_user: User = Depends(require_admin),
):
    """Admin: update existing on-device STT model configuration."""
    body = dict(payload)
    body["id"] = model_id
    try:
        entry = upsert_model_config(body, is_create=False, db=db)
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc))

    triggered = False
    if redownload:
        triggered = trigger_stt_models_sync(
            model_ids=[entry.id], force=True, entries_override=[entry]
        )

    msg = f"模型 {entry.name} 配置已更新" + ("并开始重新拉取" if triggered else "")
    return ok({"model": entry.to_dict(), "download_triggered": triggered, "message": msg}, msg=msg)


@router.delete("/admin/models/{model_id}")
async def admin_delete_stt_model(
    model_id: str,
    remove_cache: bool = Query(True),
    db: Session = Depends(get_db),
    admin_user: User = Depends(require_admin),
):
    """Admin: delete STT model config and optionally remove its cached .zip file."""
    if remove_cache:
        delete_model_cache(model_id, db=db)
    deleted = delete_model_config(model_id, db=db)
    if deleted is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=f"模型 {model_id} 不存在")
    msg = f"已删除模型配置 {deleted.name}"
    return ok({"deleted_id": deleted.id, "message": msg}, msg=msg)


@router.post("/admin/models/{model_id}/redownload")
async def admin_redownload_stt_model(
    model_id: str,
    db: Session = Depends(get_db),
    admin_user: User = Depends(require_admin),
):
    """Admin: force background redownload of specified model archive."""
    entry = get_model_config(model_id, db=db)
    if entry is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=f"模型 {model_id} 不存在")
    started = trigger_stt_models_sync(
        model_ids=[model_id], force=True, entries_override=[entry]
    )
    msg = (
        f"已触发强制重新拉取 {entry.name}"
        if started
        else "当前已有后台拉取任务在运行，请稍候重试"
    )
    return ok({"triggered": started, "message": msg}, msg=msg)


@router.delete("/admin/models/{model_id}/cache")
async def admin_clear_stt_model_cache(
    model_id: str,
    db: Session = Depends(get_db),
    admin_user: User = Depends(require_admin),
):
    """Admin: delete cached .zip file while preserving model config row."""
    entry = get_model_config(model_id, db=db)
    if entry is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=f"模型 {model_id} 不存在")
    existed = delete_model_cache(model_id, db=db)
    msg = f"已清理 {entry.name} 的本地缓存包" if existed else "本地暂无缓存文件"
    return ok({"cleared": existed, "message": msg}, msg=msg)


@router.post("/admin/models/{model_id}/upload")
async def admin_upload_stt_model_zip(
    model_id: str,
    file: UploadFile = File(...),
    db: Session = Depends(get_db),
    admin_user: User = Depends(require_admin),
):
    """Admin: upload local .zip archive to host or replace a model package."""
    entry = get_model_config(model_id, db=db)
    if entry is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=f"模型 {model_id} 不存在")

    filename = (file.filename or "").lower()
    if filename and not filename.endswith(".zip"):
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="仅支持上传 .zip 格式的模型压缩包")

    try:
        file.file.seek(0)
        target_zip, size_bytes = install_uploaded_model_zip(entry, file.file)
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc))
    finally:
        await file.close()

    sha256 = compute_sha256_cached(target_zip)
    msg = f"模型 {entry.name} 上传校验成功并已生效"
    return ok({"id": entry.id, "size_bytes": size_bytes, "sha256": sha256, "message": msg}, msg=msg)


@router.post("/admin/models/reset-defaults")
async def admin_reset_default_stt_models(
    db: Session = Depends(get_db),
    admin_user: User = Depends(require_admin),
):
    """Admin: restore default STT model catalog and manifest subscription URLs."""
    entries = reset_default_model_configs(db=db)
    msg = f"已恢复默认语音模型清单（共 {len(entries)} 项），已缓存文件保留不动"
    return ok({"count": len(entries), "message": msg}, msg=msg)


@router.get("/admin/manifest-urls")
async def admin_get_manifest_urls(
    db: Session = Depends(get_db),
    admin_user: User = Depends(require_admin),
):
    return ok({"manifest_urls": get_manifest_urls(db=db)})


@router.put("/admin/manifest-urls")
async def admin_update_manifest_urls(
    payload: ManifestUrlsPayload,
    db: Session = Depends(get_db),
    admin_user: User = Depends(require_admin),
):
    try:
        saved = set_manifest_urls(payload.manifest_urls, db=db)
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc))
    msg = "远端清单订阅地址已保存"
    return ok({"manifest_urls": saved, "message": msg}, msg=msg)


@router.post("/admin/manifest/check")
async def admin_check_remote_manifest(
    payload: ManifestCheckPayload = Body(default_factory=ManifestCheckPayload),
    db: Session = Depends(get_db),
    admin_user: User = Depends(require_admin),
):
    """Admin: fetch remote stt_models_manifest.json and preview differences."""
    try:
        return ok(check_remote_manifest(db=db, custom_url=payload.custom_url))
    except RuntimeError as exc:
        raise HTTPException(status_code=status.HTTP_502_BAD_GATEWAY, detail=str(exc))


@router.post("/admin/manifest/apply")
async def admin_apply_remote_manifest(
    payload: ManifestApplyPayload,
    db: Session = Depends(get_db),
    admin_user: User = Depends(require_admin),
):
    """Admin: apply checked remote model manifest items."""
    try:
        return ok(
            apply_manifest_updates(
                models=payload.models,
                trigger_download=payload.trigger_download,
                db=db,
            )
        )
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc))

