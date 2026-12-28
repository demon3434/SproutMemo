"""
零外部依赖（无 Jinja2、无 CDN）的移动端扫码下载落地页 HTML 渲染器。
采用知拾 Warm Stationery 温润手账纸张风格，内置微信/QQ/微博浏览器引导遮罩。
"""

from __future__ import annotations

import html
from typing import Any, Optional

_SPROUT_SVG = (
    '<svg viewBox="0 0 64 64" width="44" height="44" aria-hidden="true">'
    '<path d="M32 50V26M32 30c0-11 9-18 19-18 0 9-7 18-19 18ZM32 36c0-9-8-15-17-15 0 8 7 15 17 15Z" '
    'fill="#169863" stroke="#0e6f47" stroke-width="3" stroke-linejoin="round" stroke-linecap="round"/>'
    '</svg>'
)


def _format_apk_size(num_bytes: int) -> str:
    if num_bytes <= 0:
        return "0 B"
    mb = num_bytes / (1024.0 * 1024.0)
    if mb >= 1.0:
        return f"{mb:.1f} MB"
    return f"{num_bytes / 1024.0:.1f} KB"


def render_app_download_html(release: Optional[dict[str, Any]]) -> str:
    if release:
        ver_name = html.escape(str(release.get("version_name") or ""))
        ver_code = int(release.get("version_code") or 0)
        file_name = html.escape(str(release.get("file_name") or f"SproutMemo-v{ver_name}.apk"))
        size_text = html.escape(_format_apk_size(int(release.get("file_size") or 0)))
        uploaded_at = html.escape(str(release.get("uploaded_at") or "").replace("T", " ")[:16] or "-")
        raw_notes = str(release.get("release_notes") or "").strip() or "常规体验优化与问题修复。"
        notes_html = html.escape(raw_notes)
        sha_full = str(release.get("sha256") or "")
        sha_short = html.escape(f"{sha_full[:16]}…{sha_full[-8:]}" if len(sha_full) > 24 else sha_full)
        abi_raw = ", ".join(str(x) for x in (release.get("abi_list") or [])) or "通用"
        abi_text = html.escape(abi_raw)
        badge_html = f'<span class="badge">v{ver_name} · Build {ver_code}</span>'
        body_html = f"""
      <div id="inappBanner" class="inapp-banner">
        检测到内置浏览器环境：请点击右上角 <strong>···</strong> → <strong>在默认浏览器中打开</strong> 后再下载 APK。
      </div>
      <div class="meta-grid">
        <div class="meta-item">
          <div class="meta-label">安装包体积</div>
          <div class="meta-value">{size_text}</div>
        </div>
        <div class="meta-item">
          <div class="meta-label">发布时间</div>
          <div class="meta-value">{uploaded_at}</div>
        </div>
      </div>
      <section class="notes-box">
        <div class="notes-title">更新说明 · {abi_text}</div>
        <div class="notes-text">{notes_html}</div>
      </section>
      <a id="downloadBtn" class="btn-download" href="/api/v1/app-update/download" download="{file_name}">
        立即下载 Android 安装包
      </a>
      <p class="tip">下载完成后点击安装包并按系统提示允许安装即可覆盖更新，错题草稿与离线语音模型完整保留。</p>
      <div class="sha">SHA-256: {sha_short}</div>
"""
    else:
        badge_html = ""
        body_html = f"""
      <div class="empty-box">
        <div class="empty-icon">{_SPROUT_SVG}</div>
        <p><strong>服务端暂未发布 Android 客户端安装包</strong></p>
        <p class="empty-sub">请管理员登录 Web 后台「系统管理 → 客户端更新」上传新版签名 APK 后再扫码访问。</p>
      </div>
"""

    return f"""<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0, viewport-fit=cover" />
  <title>知拾 SproutMemo - Android 客户端下载</title>
  <style>
    :root {{
      --paper: #f8f4ec;
      --paper-2: #f1ebdd;
      --card: #fffdf8;
      --border: #d9cfbb;
      --edge: #cfc3ab;
      --ink: #2c2723;
      --muted: #6f665d;
      --accent: #169863;
      --accent-deep: #0e6f47;
      --sunny-soft: #fef6d8;
      --sunny-border: #e6be4c;
      --sunny-ink: #8a6100;
    }}
    * {{ box-sizing: border-box; margin: 0; padding: 0; }}
    body {{
      min-height: 100vh;
      font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", "Microsoft YaHei", sans-serif;
      color: var(--ink);
      background-color: var(--paper);
      background-image: linear-gradient(to right, rgba(217, 207, 187, 0.32) 1px, transparent 1px),
                        linear-gradient(to bottom, rgba(217, 207, 187, 0.32) 1px, transparent 1px);
      background-size: 24px 24px;
      display: flex;
      align-items: center;
      justify-content: center;
      padding: 24px 16px;
    }}
    .card {{
      position: relative;
      width: 100%;
      max-width: 440px;
      background: var(--card);
      border: 2px solid var(--border);
      border-radius: 22px;
      padding: 28px 22px 24px;
      box-shadow: 0 6px 0 0 var(--edge), 0 18px 36px rgba(44, 39, 35, 0.1);
    }}
    .tape {{
      position: absolute;
      top: -11px;
      right: 28px;
      width: 68px;
      height: 20px;
      border-radius: 4px;
      background: rgba(246, 201, 69, 0.52);
      border: 1px dashed rgba(194, 142, 18, 0.45);
      transform: rotate(6deg);
    }}
    .hero {{ display: flex; flex-direction: column; align-items: center; text-align: center; gap: 10px; margin-bottom: 20px; }}
    .logo-wrap {{
      width: 78px; height: 78px; padding: 6px; border-radius: 20px;
      background: var(--paper-2); border: 2px solid var(--border);
      box-shadow: 0 4px 0 0 var(--edge);
      display: flex; align-items: center; justify-content: center;
    }}
    .logo {{ width: 100%; height: 100%; border-radius: 13px; object-fit: cover; }}
    h1 {{ font-size: 1.42rem; font-weight: 800; letter-spacing: 0.4px; }}
    .subtitle {{ font-size: 0.86rem; color: var(--muted); }}
    .badge {{
      display: inline-flex; align-items: center; padding: 4px 12px; border-radius: 999px;
      background: var(--sunny-soft); border: 1.5px dashed var(--sunny-border);
      color: var(--sunny-ink); font-size: 0.84rem; font-weight: 800;
    }}
    .meta-grid {{ display: grid; grid-template-columns: 1fr 1fr; gap: 10px; margin-bottom: 14px; }}
    .meta-item {{ background: var(--paper-2); border: 1.5px solid var(--border); border-radius: 12px; padding: 10px 12px; }}
    .meta-label {{ font-size: 0.72rem; color: var(--muted); margin-bottom: 3px; font-weight: 700; }}
    .meta-value {{ font-size: 0.88rem; font-weight: 800; word-break: break-all; }}
    .notes-box {{ background: var(--paper); border: 1.5px dashed var(--border); border-radius: 14px; padding: 13px 14px; margin-bottom: 16px; }}
    .notes-title {{ font-size: 0.78rem; font-weight: 800; color: var(--accent-deep); margin-bottom: 7px; }}
    .notes-text {{ font-size: 0.88rem; line-height: 1.65; white-space: pre-wrap; word-break: break-word; max-height: 210px; overflow-y: auto; }}
    .btn-download {{
      display: flex; align-items: center; justify-content: center; width: 100%;
      padding: 13px 18px; border-radius: 14px; text-decoration: none;
      background: var(--accent); color: #fff; font-size: 1rem; font-weight: 800;
      border: 2px solid var(--accent-deep); box-shadow: 0 4px 0 0 var(--accent-deep);
    }}
    .btn-download:active {{ transform: translateY(2px); box-shadow: 0 2px 0 0 var(--accent-deep); }}
    .tip {{ margin-top: 13px; font-size: 0.78rem; line-height: 1.55; color: var(--muted); text-align: center; }}
    .sha {{ margin-top: 9px; font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: 0.7rem; color: var(--muted); text-align: center; word-break: break-all; }}
    .empty-box {{ text-align: center; padding: 20px 10px 8px; line-height: 1.7; font-size: 0.92rem; }}
    .empty-icon {{ margin-bottom: 8px; }}
    .empty-sub {{ margin-top: 6px; font-size: 0.84rem; color: var(--muted); }}
    .inapp-banner {{
      display: none; margin-bottom: 13px; padding: 10px 12px; border-radius: 12px;
      background: var(--sunny-soft); border: 1.5px solid var(--sunny-border);
      color: var(--sunny-ink); font-size: 0.82rem; line-height: 1.5;
    }}
    .inapp-banner.visible {{ display: block; }}
    .inapp-mask {{
      display: none; position: fixed; inset: 0; background: rgba(44, 39, 35, 0.72);
      z-index: 999; padding: 22px 20px; text-align: right;
    }}
    .inapp-mask.visible {{ display: block; }}
    .inapp-arrow {{ display: inline-block; font-size: 2.2rem; color: #f6c945; margin-right: 10px; line-height: 1; }}
    .inapp-panel {{
      margin: 14px auto 0; max-width: 340px; background: var(--card);
      border: 2px solid var(--sunny-border); border-radius: 16px; padding: 18px;
      text-align: left; line-height: 1.65; box-shadow: 0 6px 0 0 var(--edge);
    }}
    .inapp-panel h2 {{ font-size: 1rem; color: var(--sunny-ink); margin-bottom: 8px; }}
    .inapp-panel p {{ font-size: 0.88rem; color: var(--ink); }}
    .inapp-close {{
      margin-top: 14px; width: 100%; padding: 9px 12px; border-radius: 10px;
      border: 1.5px solid var(--border); background: var(--paper-2);
      color: var(--ink); font-size: 0.86rem; font-weight: 800; cursor: pointer;
    }}
  </style>
</head>
<body>
  <div id="inappMask" class="inapp-mask" role="dialog" aria-modal="true" aria-label="浏览器打开提示">
    <div class="inapp-arrow">↗</div>
    <div class="inapp-panel">
      <h2>请在默认浏览器中打开</h2>
      <p>检测到您正在微信、QQ 或微博内置浏览器中访问，内置浏览器通常会拦截 APK 下载。</p>
      <p style="margin-top:8px;">请点击右上角 <strong>···</strong> 菜单，选择<strong>「在默认浏览器中打开」</strong>即可顺畅下载安装。</p>
      <button id="closeMaskBtn" type="button" class="inapp-close">我知道了</button>
    </div>
  </div>
  <main class="card">
    <div class="tape" aria-hidden="true"></div>
    <div class="hero">
      <div class="logo-wrap">
        <img class="logo" src="/icon.png" alt="知拾" onerror="this.style.display='none';this.nextElementSibling.style.display='block';" />
        <span style="display:none;">{_SPROUT_SVG}</span>
      </div>
      <h1>知拾 SproutMemo</h1>
      <p class="subtitle">温润手账错题本 · 家庭自托管 Android 客户端</p>
      {badge_html}
    </div>
    {body_html}
  </main>
  <script>
    (function () {{
      var isInApp = /MicroMessenger|QQ\\/|Weibo/i.test(navigator.userAgent || '');
      if (!isInApp) return;
      var mask = document.getElementById('inappMask');
      var banner = document.getElementById('inappBanner');
      var closeBtn = document.getElementById('closeMaskBtn');
      var downloadBtn = document.getElementById('downloadBtn');
      if (mask) mask.classList.add('visible');
      if (banner) banner.classList.add('visible');
      function closeMask() {{ if (mask) mask.classList.remove('visible'); }}
      if (closeBtn) closeBtn.addEventListener('click', closeMask);
      var downOnMask = false;
      if (mask) {{
        mask.addEventListener('pointerdown', function (e) {{ downOnMask = (e.target === mask); }});
        mask.addEventListener('click', function (e) {{ if (e.target === mask && downOnMask) closeMask(); downOnMask = false; }});
      }}
      document.addEventListener('keydown', function (e) {{ if (e.key === 'Escape') closeMask(); }});
      if (downloadBtn) downloadBtn.addEventListener('click', function (e) {{ e.preventDefault(); if (mask) mask.classList.add('visible'); }});
    }})();
  </script>
</body>
</html>
"""

