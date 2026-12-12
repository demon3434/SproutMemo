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
    throw new Error(payload?.msg || payload?.detail || `${fallbackMsg} (HTTP ${res.status})`);
  }
  return payload?.data ?? payload;
}

export async function fetchAdminSttModels() {
  const res = await api.get('/stt/admin/models');
  return unwrapJson(res, '加载语音模型列表失败');
}

export async function createAdminSttModel(payload, autoDownload = true) {
  const res = await api.post(
    `/stt/admin/models?auto_download=${autoDownload ? 'true' : 'false'}`,
    payload
  );
  return unwrapJson(res, '创建语音模型失败');
}

export async function updateAdminSttModel(modelId, payload, redownload = false) {
  const res = await api.put(
    `/stt/admin/models/${encodeURIComponent(modelId)}?redownload=${redownload ? 'true' : 'false'}`,
    payload
  );
  return unwrapJson(res, '更新语音模型失败');
}

export async function deleteAdminSttModel(modelId, removeCache = true) {
  const res = await api.delete(
    `/stt/admin/models/${encodeURIComponent(modelId)}?remove_cache=${removeCache ? 'true' : 'false'}`
  );
  return unwrapJson(res, '删除语音模型失败');
}

export async function redownloadAdminSttModel(modelId) {
  const res = await api.post(`/stt/admin/models/${encodeURIComponent(modelId)}/redownload`, {});
  return unwrapJson(res, '触发重新拉取失败');
}

export async function clearAdminSttModelCache(modelId) {
  const res = await api.delete(`/stt/admin/models/${encodeURIComponent(modelId)}/cache`);
  return unwrapJson(res, '清理模型缓存失败');
}

export async function resetDefaultSttModels() {
  const res = await api.post('/stt/admin/models/reset-defaults', {});
  return unwrapJson(res, '恢复默认清单失败');
}

export async function updateManifestUrls(urls) {
  const res = await api.put('/stt/admin/manifest-urls', { manifest_urls: urls });
  return unwrapJson(res, '保存远端清单订阅地址失败');
}

export async function checkRemoteManifest(customUrl = '') {
  const body = customUrl && customUrl.trim() ? { custom_url: customUrl.trim() } : {};
  const res = await api.post('/stt/admin/manifest/check', body);
  return unwrapJson(res, '检查远端模型清单失败');
}

export async function applyRemoteManifest(models, triggerDownload = true) {
  const res = await api.post('/stt/admin/manifest/apply', {
    models,
    trigger_download: triggerDownload
  });
  return unwrapJson(res, '应用远端模型清单失败');
}

export function uploadAdminSttModelZip(modelId, file, onProgress) {
  return new Promise((resolve, reject) => {
    const formData = new FormData();
    formData.append('file', file);

    const xhr = new XMLHttpRequest();
    xhr.open('POST', `${BASE_URL}/stt/admin/models/${encodeURIComponent(modelId)}/upload`, true);
    const token = tokens.getAccess();
    if (token) {
      xhr.setRequestHeader('Authorization', `Bearer ${token}`);
    }

    xhr.upload.onprogress = (evt) => {
      if (evt.lengthComputable && typeof onProgress === 'function') {
        const pct = Math.min(99, Math.max(1, Math.round((evt.loaded / evt.total) * 100)));
        onProgress(pct);
      }
    };

    xhr.onload = () => {
      let json = null;
      try {
        json = JSON.parse(xhr.responseText || '{}');
      } catch {
        json = null;
      }
      if (xhr.status >= 200 && xhr.status < 300 && (!json || !json.code || json.code === 200)) {
        resolve(json?.data ?? json);
      } else {
        reject(new Error(json?.msg || json?.detail || `上传失败 (HTTP ${xhr.status})`));
      }
    };

    xhr.onerror = () => reject(new Error('网络错误，模型包上传中断'));
    xhr.send(formData);
  });
}

export function formatFileSizeMB(bytes) {
  if (!bytes || bytes <= 0) return '0 MB';
  const mb = bytes / (1024 * 1024);
  if (mb >= 10) return `${Math.round(mb)} MB`;
  if (mb >= 0.1) return `${mb.toFixed(1)} MB`;
  return `${Math.max(1, Math.round(bytes / 1024))} KB`;
}

