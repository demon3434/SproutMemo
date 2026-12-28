import { api, tokens } from './api.js';

const BASE_URL = import.meta.env.VITE_API_URL || 'http://localhost:8000/api/v1';

async function unwrapJson(res, fallbackMsg) {
  let payload = null;
  try {
    payload = await res.json();
  } catch {
    throw new Error(`${fallbackMsg} (HTTP ${res.status})`);
  }
  if (!res.ok || (payload && payload.code && payload.code !== 200)) {
    const err = new Error(payload?.msg || payload?.detail || `${fallbackMsg} (HTTP ${res.status})`);
    err.status = res.status;
    err.data = payload?.data ?? null;
    throw err;
  }
  return payload?.data ?? payload;
}

/** 免登录静默探测最新 Android 客户端元数据（绝不触发全局登出） */
export async function fetchPublicLatestApp() {
  const res = await fetch(`${BASE_URL}/app-update/latest`, {
    method: 'GET',
    cache: 'no-store'
  });
  return unwrapJson(res, '获取最新客户端信息失败');
}

/** 管理员查询当前托管的安装包详情 */
export async function fetchAdminAppRelease() {
  const res = await api.get('/app-update/admin/current', { cache: 'no-store' });
  return unwrapJson(res, '加载当前线上版本失败');
}

/** 管理员流式上传新版 APK（带上传进度回调、401 自动续期重试与 HTTP 409 冲突结构化透传） */
async function tryRefreshAccessToken() {
  const refreshToken = tokens.getRefresh();
  if (!refreshToken) return false;
  try {
    const res = await fetch(`${BASE_URL}/auth/refresh`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ refresh_token: refreshToken })
    });
    if (!res.ok) return false;
    const payload = await res.json();
    if (payload?.code === 200 && payload?.data?.access_token) {
      tokens.set(payload.data.access_token, payload.data.refresh_token);
      return true;
    }
  } catch {
    // 忽略刷新异常，由上层提示失败
  }
  return false;
}

export function uploadAdminAppApk(file, releaseNotes, allowDowngrade, onProgress, retried = false) {
  return new Promise((resolve, reject) => {
    const formData = new FormData();
    formData.append('file', file);
    formData.append('release_notes', releaseNotes || '');
    formData.append('allow_downgrade', allowDowngrade ? 'true' : 'false');

    const xhr = new XMLHttpRequest();
    xhr.open('POST', `${BASE_URL}/app-update/admin/upload`, true);
    xhr.timeout = 600_000;

    const token = tokens.getAccess();
    if (token) {
      xhr.setRequestHeader('Authorization', `Bearer ${token}`);
    }

    xhr.upload.onprogress = (evt) => {
      if (evt.lengthComputable && typeof onProgress === 'function') {
        const pct = Math.min(100, Math.round((evt.loaded / evt.total) * 100));
        onProgress(pct);
      }
    };

    xhr.onload = async () => {
      if (xhr.status === 401 && !retried) {
        const refreshed = await tryRefreshAccessToken();
        if (refreshed) {
          try {
            resolve(await uploadAdminAppApk(file, releaseNotes, allowDowngrade, onProgress, true));
            return;
          } catch (retryErr) {
            reject(retryErr);
            return;
          }
        }
        tokens.clear();
        window.dispatchEvent(new Event('logout'));
      }
      let json = null;
      try {
        json = JSON.parse(xhr.responseText || '{}');
      } catch {
        json = null;
      }
      if (xhr.status >= 200 && xhr.status < 300 && (!json || !json.code || json.code === 200)) {
        resolve(json?.data ?? json);
        return;
      }
      const err = new Error(json?.msg || json?.detail || `上传失败 (HTTP ${xhr.status})`);
      err.status = xhr.status;
      err.conflict = xhr.status === 409 ? (json?.data ?? null) : null;
      reject(err);
    };

    xhr.onerror = () => reject(new Error('网络错误，APK 安装包上传中断'));
    xhr.ontimeout = () => reject(new Error('上传超时，请检查网络连接后重试'));
    xhr.send(formData);
  });
}

/** 管理员单独更新版本说明（不重新上传 APK） */
export async function updateAdminAppReleaseNotes(releaseNotes) {
  const res = await api.patch('/app-update/admin/release-notes', {
    release_notes: releaseNotes || ''
  });
  return unwrapJson(res, '更新版本说明失败');
}

/** 管理员下架并删除当前托管的安装包 */
export async function deleteAdminAppRelease() {
  const res = await api.delete('/app-update/admin/current');
  return unwrapJson(res, '下架客户端安装包失败');
}

export function formatApkSize(bytes) {
  if (!bytes || bytes <= 0) return '0 B';
  const mb = bytes / (1024 * 1024);
  if (mb >= 1) return `${mb.toFixed(1)} MB`;
  return `${Math.max(1, Math.round(bytes / 1024))} KB`;
}

export function formatApkTime(isoStr) {
  if (!isoStr) return '-';
  return String(isoStr).replace('T', ' ').slice(0, 16);
}
