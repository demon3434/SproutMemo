import json
import re
import threading
from dataclasses import dataclass
from datetime import datetime, timezone
from typing import Any, Callable, Optional, TypeVar

from sqlalchemy.orm import Session

from app.db.session import SessionLocal
from app.models.stt import SttManifestSource, SttModel

_REGISTRY_LOCK = threading.RLock()
_MODEL_ID_PATTERN = re.compile(r"^[a-z0-9][a-z0-9_-]{1,63}$")
_URL_PATTERN = re.compile(r"^https?://[^\s]+$", re.IGNORECASE)
_T = TypeVar("_T")

# Aligned with Android sherpa-onnx-2.0.3.aar supported offline ASR families
SUPPORTED_ENGINE_TYPES: tuple[dict[str, str], ...] = (
    {"value": "offline_sensevoice", "label": "SenseVoice（多语种中文/标点/情感）"},
    {"value": "offline_paraformer", "label": "Paraformer（达摩院纯中文/双语非自回归）"},
    {"value": "offline_whisper", "label": "Whisper（OpenAI Encoder+Decoder 多语种）"},
    {"value": "offline_transducer", "label": "Zipformer/Conformer Transducer（Encoder+Decoder+Joiner）"},
    {"value": "offline_fire_red_asr", "label": "FireRedASR（小红书 Encoder+Decoder 高精中文）"},
    {"value": "offline_fire_red_asr_ctc", "label": "FireRedASR CTC（单文件轻量中文）"},
    {"value": "offline_dolphin", "label": "Dolphin（多方言中文 CTC 单文件）"},
    {"value": "offline_zipformer_ctc", "label": "Zipformer CTC（单文件高效识别）"},
)

SUPPORTED_ENGINE_TYPE_SET: frozenset[str] = frozenset(
    item["value"] for item in SUPPORTED_ENGINE_TYPES
)

DEFAULT_MANIFEST_URLS: list[str] = [
    "https://gh-proxy.com/https://raw.githubusercontent.com/demon3434/SproutMemo/main/stt_models_manifest.json",
    "https://raw.githubusercontent.com/demon3434/SproutMemo/main/stt_models_manifest.json",
]

DEFAULT_MODEL_ENTRIES: list[dict[str, Any]] = [
    {
        "id": "sensevoice_small_int8",
        "name": "SenseVoiceSmall 中文增强版",
        "version": "2024-07-17",
        "engine_type": "offline_sensevoice",
        "badge": "推荐 · 中文高精",
        "description": "阿里通义多语种中文语音模型，普通话、方言与中英混杂准确率极高，原生自带中文标点与数字转换",
        "archive_name": "sensevoice_small_int8.zip",
        "approx_size_mb": 228,
        "recommended": True,
        "required_files": ["model.int8.onnx", "tokens.txt"],
        "min_total_onnx_bytes": 150 * 1024 * 1024,
        "file_mirror_bases": [
            "https://modelscope.cn/models/mariolux/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/master",
            "https://hf-mirror.com/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main",
            "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main",
        ],
        "fallback_tar_bz2_urls": [
            "https://gh-proxy.com/https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.tar.bz2",
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.tar.bz2",
        ],
        "prefer_tar_first": False,
        "sort_order": 10,
    },
    {
        "id": "paraformer_zh_small_int8",
        "name": "Paraformer 纯中文轻量版",
        "version": "2024-03-09",
        "engine_type": "offline_paraformer",
        "badge": "省空间 · 纯中文",
        "description": "阿里达摩院纯中文非自回归轻量模型，存储与运行内存占用极低，适合小内存或存储紧张机型",
        "archive_name": "paraformer_zh_small_int8.zip",
        "approx_size_mb": 75,
        "recommended": False,
        "required_files": ["model.int8.onnx", "tokens.txt"],
        "min_total_onnx_bytes": 40 * 1024 * 1024,
        "file_mirror_bases": [
            "https://hf-mirror.com/csukuangfj/sherpa-onnx-paraformer-zh-small-2024-03-09/resolve/main",
            "https://huggingface.co/csukuangfj/sherpa-onnx-paraformer-zh-small-2024-03-09/resolve/main",
        ],
        "fallback_tar_bz2_urls": [
            "https://modelscope.cn/models/ZhaoChaoqun/sherpa-onnx-asr-models/resolve/master/sherpa-onnx-paraformer-zh-small-2024-03-09.tar.bz2",
            "https://gh-proxy.com/https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-paraformer-zh-small-2024-03-09.tar.bz2",
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-paraformer-zh-small-2024-03-09.tar.bz2",
        ],
        "prefer_tar_first": True,
        "sort_order": 20,
    },
]


@dataclass(frozen=True)
class SttModelConfigEntry:
    """Persistent on-device offline STT model configuration entry."""

    id: str
    name: str
    version: str
    engine_type: str
    badge: str
    description: str
    archive_name: str
    approx_size_mb: int
    recommended: bool
    required_files: tuple[str, ...]
    min_total_onnx_bytes: int
    file_mirror_bases: tuple[str, ...]
    fallback_tar_bz2_urls: tuple[str, ...]
    prefer_tar_first: bool = False
    sort_order: int = 100

    def to_dict(self) -> dict[str, Any]:
        return {
            "id": self.id,
            "name": self.name,
            "version": self.version,
            "engine_type": self.engine_type,
            "badge": self.badge,
            "description": self.description,
            "archive_name": self.archive_name,
            "approx_size_mb": self.approx_size_mb,
            "recommended": self.recommended,
            "required_files": list(self.required_files),
            "min_total_onnx_bytes": self.min_total_onnx_bytes,
            "file_mirror_bases": list(self.file_mirror_bases),
            "fallback_tar_bz2_urls": list(self.fallback_tar_bz2_urls),
            "prefer_tar_first": self.prefer_tar_first,
        }


def _run_with_db(db: Optional[Session], fn: Callable[[Session], _T]) -> _T:
    if db is not None:
        return fn(db)
    session = SessionLocal()
    try:
        return fn(session)
    finally:
        session.close()


def _clean_str_list(values: Any) -> list[str]:
    if not isinstance(values, (list, tuple)):
        return []
    result: list[str] = []
    seen: set[str] = set()
    for v in values:
        s = str(v).strip()
        if s and s not in seen:
            seen.add(s)
            result.append(s)
    return result


def validate_and_normalize_model_dict(raw: dict[str, Any]) -> dict[str, Any]:
    """Validate and normalize a single model config payload; raises ValueError on invalid input."""
    if not isinstance(raw, dict):
        raise ValueError("模型配置必须为 JSON 对象")

    model_id = str(raw.get("id", "")).strip().lower()
    if not _MODEL_ID_PATTERN.match(model_id):
        raise ValueError("模型 ID 仅允许小写字母、数字、下划线或连字符，长度 2~64 位且需以字母或数字开头")

    name = str(raw.get("name", "")).strip()
    if not name or len(name) > 80:
        raise ValueError("模型名称不能为空且长度不超过 80 字")

    version = str(raw.get("version", "")).strip()[:40] or "1.0"
    engine_type = str(raw.get("engine_type", "")).strip()
    if engine_type not in SUPPORTED_ENGINE_TYPE_SET:
        raise ValueError(f"不支持的引擎家族: {engine_type}")

    badge = str(raw.get("badge", "")).strip()[:32]
    description = str(raw.get("description", "")).strip()[:300]

    archive_name = str(raw.get("archive_name", "")).strip() or f"{model_id}.zip"
    if "/" in archive_name or "\\" in archive_name or ".." in archive_name or not archive_name.endswith(".zip"):
        archive_name = f"{model_id}.zip"

    try:
        approx_size_mb = max(1, int(raw.get("approx_size_mb", 50)))
    except (TypeError, ValueError):
        approx_size_mb = 50

    recommended = bool(raw.get("recommended", False))

    required_files = _clean_str_list(raw.get("required_files") or ["model.int8.onnx", "tokens.txt"])
    if not required_files:
        raise ValueError("必需文件清单 (required_files) 不能为空")
    for fname in required_files:
        if "/" in fname or "\\" in fname or ".." in fname:
            raise ValueError(f"必需文件名非法（不可包含路径分隔符）: {fname}")
    if not any(f.endswith(".onnx") for f in required_files):
        raise ValueError("必需文件清单必须包含至少一个 .onnx 模型权重文件")
    if "tokens.txt" not in required_files:
        raise ValueError("必需文件清单必须包含 tokens.txt 词表文件")

    try:
        min_bytes = max(1024 * 1024, int(raw.get("min_total_onnx_bytes", 5 * 1024 * 1024)))
    except (TypeError, ValueError):
        min_bytes = 5 * 1024 * 1024

    file_mirrors = [u.rstrip("/") for u in _clean_str_list(raw.get("file_mirror_bases"))]
    tar_urls = _clean_str_list(raw.get("fallback_tar_bz2_urls"))
    for url in file_mirrors + tar_urls:
        if not _URL_PATTERN.match(url):
            raise ValueError(f"镜像源地址格式非法（仅支持 http/https）: {url}")

    prefer_tar_first = bool(raw.get("prefer_tar_first", False))
    try:
        sort_order = int(raw.get("sort_order", 100))
    except (TypeError, ValueError):
        sort_order = 100

    return {
        "id": model_id,
        "name": name,
        "version": version,
        "engine_type": engine_type,
        "badge": badge,
        "description": description,
        "archive_name": archive_name,
        "approx_size_mb": approx_size_mb,
        "recommended": recommended,
        "required_files": required_files,
        "min_total_onnx_bytes": min_bytes,
        "file_mirror_bases": file_mirrors,
        "fallback_tar_bz2_urls": tar_urls,
        "prefer_tar_first": prefer_tar_first,
        "sort_order": sort_order,
    }


def _parse_json_list(raw: str, fallback: list[str]) -> tuple[str, ...]:
    try:
        loaded = json.loads(raw)
        if isinstance(loaded, list):
            return tuple(str(x) for x in loaded if str(x).strip())
    except Exception:
        pass
    return tuple(fallback)


def _orm_to_entry(row: SttModel) -> SttModelConfigEntry:
    return SttModelConfigEntry(
        id=row.id,
        name=row.name,
        version=row.version or "1.0",
        engine_type=row.engine_type,
        badge=row.badge or "",
        description=row.description or "",
        archive_name=row.archive_name or f"{row.id}.zip",
        approx_size_mb=int(row.approx_size_mb or 50),
        recommended=bool(row.recommended),
        required_files=_parse_json_list(row.required_files_json, ["model.int8.onnx", "tokens.txt"]),
        min_total_onnx_bytes=int(row.min_total_onnx_bytes or 5 * 1024 * 1024),
        file_mirror_bases=_parse_json_list(row.file_mirror_bases_json, []),
        fallback_tar_bz2_urls=_parse_json_list(row.fallback_tar_bz2_urls_json, []),
        prefer_tar_first=bool(row.prefer_tar_first),
        sort_order=int(row.sort_order or 100),
    )


def _apply_norm_to_orm(row: SttModel, norm: dict[str, Any], sort_order: Optional[int] = None) -> None:
    row.name = norm["name"]
    row.version = norm["version"]
    row.engine_type = norm["engine_type"]
    row.badge = norm["badge"]
    row.description = norm["description"]
    row.archive_name = norm["archive_name"]
    row.approx_size_mb = norm["approx_size_mb"]
    row.recommended = norm["recommended"]
    row.required_files_json = json.dumps(norm["required_files"], ensure_ascii=False)
    row.min_total_onnx_bytes = norm["min_total_onnx_bytes"]
    row.file_mirror_bases_json = json.dumps(norm["file_mirror_bases"], ensure_ascii=False)
    row.fallback_tar_bz2_urls_json = json.dumps(norm["fallback_tar_bz2_urls"], ensure_ascii=False)
    row.prefer_tar_first = norm["prefer_tar_first"]
    if sort_order is not None:
        row.sort_order = sort_order
    row.updated_at = datetime.now(timezone.utc)


def seed_default_stt_data(db: Session) -> None:
    """Idempotently seed default STT model rows and manifest sources when tables are empty."""
    with _REGISTRY_LOCK:
        dirty = False
        now = datetime.now(timezone.utc)
        if db.query(SttModel).count() == 0:
            for item in DEFAULT_MODEL_ENTRIES:
                norm = validate_and_normalize_model_dict(item)
                row = SttModel(id=norm["id"], created_at=now, updated_at=now)
                _apply_norm_to_orm(row, norm, sort_order=norm["sort_order"])
                db.add(row)
            dirty = True

        if db.query(SttManifestSource).count() == 0:
            for idx, url in enumerate(DEFAULT_MANIFEST_URLS):
                db.add(SttManifestSource(url=url, sort_order=(idx + 1) * 10, created_at=now))
            dirty = True

        if dirty:
            db.commit()


def list_model_configs(db: Optional[Session] = None) -> list[SttModelConfigEntry]:
    def _query(session: Session) -> list[SttModelConfigEntry]:
        rows = (
            session.query(SttModel)
            .order_by(SttModel.sort_order.asc(), SttModel.created_at.asc(), SttModel.id.asc())
            .all()
        )
        return [_orm_to_entry(r) for r in rows]

    return _run_with_db(db, _query)


def get_model_config(model_id: str, db: Optional[Session] = None) -> Optional[SttModelConfigEntry]:
    def _query(session: Session) -> Optional[SttModelConfigEntry]:
        row = session.query(SttModel).filter(SttModel.id == model_id).first()
        return _orm_to_entry(row) if row is not None else None

    return _run_with_db(db, _query)


def upsert_model_config(
    raw: dict[str, Any], is_create: bool = False, db: Optional[Session] = None
) -> SttModelConfigEntry:
    norm = validate_and_normalize_model_dict(raw)

    def _op(session: Session) -> SttModelConfigEntry:
        with _REGISTRY_LOCK:
            existing = session.query(SttModel).filter(SttModel.id == norm["id"]).first()
            if is_create and existing is not None:
                raise ValueError(f"模型标识 '{norm['id']}' 已存在，请使用其他 ID 或直接编辑")
            if not is_create and existing is None:
                raise ValueError(f"模型标识 '{norm['id']}' 不存在")

            if existing is None:
                max_order = (
                    session.query(SttModel.sort_order)
                    .order_by(SttModel.sort_order.desc())
                    .first()
                )
                next_order = (max_order[0] + 10) if max_order else 10
                now = datetime.now(timezone.utc)
                row = SttModel(id=norm["id"], created_at=now, updated_at=now)
                _apply_norm_to_orm(row, norm, sort_order=raw.get("sort_order", next_order))
                session.add(row)
            else:
                row = existing
                _apply_norm_to_orm(row, norm)

            session.commit()
            session.refresh(row)
            return _orm_to_entry(row)

    return _run_with_db(db, _op)


def batch_upsert_model_configs(
    raw_list: list[dict[str, Any]], db: Optional[Session] = None
) -> list[SttModelConfigEntry]:
    normalized = [validate_and_normalize_model_dict(item) for item in raw_list]

    def _op(session: Session) -> list[SttModelConfigEntry]:
        with _REGISTRY_LOCK:
            result_rows: list[SttModel] = []
            max_order_row = (
                session.query(SttModel.sort_order).order_by(SttModel.sort_order.desc()).first()
            )
            next_order = (max_order_row[0] + 10) if max_order_row else 10
            now = datetime.now(timezone.utc)
            for norm in normalized:
                existing = session.query(SttModel).filter(SttModel.id == norm["id"]).first()
                if existing is None:
                    row = SttModel(id=norm["id"], created_at=now, updated_at=now)
                    _apply_norm_to_orm(row, norm, sort_order=next_order)
                    next_order += 10
                    session.add(row)
                else:
                    row = existing
                    _apply_norm_to_orm(row, norm)
                result_rows.append(row)
            session.commit()
            for r in result_rows:
                session.refresh(r)
            return [_orm_to_entry(r) for r in result_rows]

    return _run_with_db(db, _op)


def delete_model_config(model_id: str, db: Optional[Session] = None) -> Optional[SttModelConfigEntry]:
    def _op(session: Session) -> Optional[SttModelConfigEntry]:
        with _REGISTRY_LOCK:
            row = session.query(SttModel).filter(SttModel.id == model_id).first()
            if row is None:
                return None
            entry = _orm_to_entry(row)
            session.delete(row)
            session.commit()
            return entry

    return _run_with_db(db, _op)


def reset_default_model_configs(db: Optional[Session] = None) -> list[SttModelConfigEntry]:
    def _op(session: Session) -> list[SttModelConfigEntry]:
        with _REGISTRY_LOCK:
            session.query(SttModel).delete()
            session.query(SttManifestSource).delete()
            now = datetime.now(timezone.utc)
            rows: list[SttModel] = []
            for item in DEFAULT_MODEL_ENTRIES:
                norm = validate_and_normalize_model_dict(item)
                row = SttModel(id=norm["id"], created_at=now, updated_at=now)
                _apply_norm_to_orm(row, norm, sort_order=norm["sort_order"])
                session.add(row)
                rows.append(row)
            for idx, url in enumerate(DEFAULT_MANIFEST_URLS):
                session.add(SttManifestSource(url=url, sort_order=(idx + 1) * 10, created_at=now))
            session.commit()
            return [_orm_to_entry(r) for r in rows]

    return _run_with_db(db, _op)


def get_manifest_urls(db: Optional[Session] = None) -> list[str]:
    def _query(session: Session) -> list[str]:
        rows = (
            session.query(SttManifestSource)
            .order_by(SttManifestSource.sort_order.asc(), SttManifestSource.id.asc())
            .all()
        )
        urls = [r.url for r in rows if r.url]
        return urls or list(DEFAULT_MANIFEST_URLS)

    return _run_with_db(db, _query)


def set_manifest_urls(urls: list[str], db: Optional[Session] = None) -> list[str]:
    cleaned = _clean_str_list(urls)
    if not cleaned:
        raise ValueError("远端清单订阅地址列表不能为空")
    for u in cleaned:
        if not _URL_PATTERN.match(u):
            raise ValueError(f"远端清单地址格式非法（仅支持 http/https）: {u}")

    def _op(session: Session) -> list[str]:
        with _REGISTRY_LOCK:
            session.query(SttManifestSource).delete()
            now = datetime.now(timezone.utc)
            for idx, u in enumerate(cleaned):
                session.add(SttManifestSource(url=u, sort_order=(idx + 1) * 10, created_at=now))
            session.commit()
            return cleaned

    return _run_with_db(db, _op)

