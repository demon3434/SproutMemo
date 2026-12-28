<template>
  <div class="qr-box">
    <div class="qr-frame" :style="{ width: `${size + 16}px`, height: `${size + 16}px` }">
      <img v-if="qrDataUrl" :src="qrDataUrl" :width="size" :height="size" alt="下载二维码" class="qr-img" />
      <div v-else class="qr-empty">{{ renderError || '暂无链接' }}</div>
    </div>

    <div v-if="showActions && qrDataUrl" class="qr-actions">
      <button type="button" class="btn btn-secondary qr-btn" @click="copyUrl">
        <AppIcon name="link" :size="14" />
        <span>复制链接</span>
      </button>
      <button type="button" class="btn btn-secondary qr-btn" @click="saveQrImage">
        <AppIcon name="download" :size="14" />
        <span>保存二维码</span>
      </button>
    </div>

    <div v-if="tipText" class="qr-tip">{{ tipText }}</div>
  </div>
</template>

<script setup>
import { ref, watch } from 'vue';
import QRCode from 'qrcode';
import AppIcon from './AppIcon.vue';

const props = defineProps({
  url: { type: String, required: true },
  size: { type: Number, default: 200 },
  downloadFilename: { type: String, default: 'sproutmemo-download-qr.png' },
  showActions: { type: Boolean, default: true }
});

const emit = defineEmits(['copied', 'saved']);

const qrDataUrl = ref('');
const renderError = ref('');
const tipText = ref('');
let tipTimer = null;

function flashTip(text) {
  tipText.value = text;
  if (tipTimer) window.clearTimeout(tipTimer);
  tipTimer = window.setTimeout(() => {
    tipText.value = '';
  }, 2400);
}

async function renderQr() {
  const target = (props.url || '').trim();
  if (!target) {
    qrDataUrl.value = '';
    renderError.value = '';
    return;
  }
  try {
    qrDataUrl.value = await QRCode.toDataURL(target, {
      width: props.size,
      margin: 2,
      errorCorrectionLevel: 'M',
      color: {
        dark: '#2c2723',
        light: '#ffffff'
      }
    });
    renderError.value = '';
  } catch {
    qrDataUrl.value = '';
    renderError.value = '二维码生成失败，请检查链接格式';
  }
}

watch(() => [props.url, props.size], renderQr, { immediate: true });

async function copyUrl() {
  const target = (props.url || '').trim();
  if (!target) return;
  try {
    if (navigator.clipboard && window.isSecureContext) {
      await navigator.clipboard.writeText(target);
    } else {
      const textarea = document.createElement('textarea');
      textarea.value = target;
      textarea.setAttribute('readonly', '');
      textarea.style.position = 'fixed';
      textarea.style.left = '-9999px';
      document.body.appendChild(textarea);
      textarea.select();
      document.execCommand('copy');
      document.body.removeChild(textarea);
    }
    flashTip('已复制下载链接');
    emit('copied', target);
  } catch {
    flashTip('复制失败，请手动复制');
  }
}

function saveQrImage() {
  if (!qrDataUrl.value) return;
  const link = document.createElement('a');
  link.href = qrDataUrl.value;
  link.download = props.downloadFilename;
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  flashTip('已保存二维码图片');
  emit('saved', props.downloadFilename);
}
</script>

<style scoped>
.qr-box {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
}

.qr-frame {
  display: flex;
  align-items: center;
  justify-content: center;
  background: #ffffff;
  border: 2px solid var(--border);
  border-radius: 16px;
  padding: 8px;
  box-shadow: 0 4px 0 0 var(--color-edge);
}

.qr-img {
  display: block;
  border-radius: 8px;
}

.qr-empty {
  font-size: 0.78rem;
  color: var(--text-muted);
  text-align: center;
  padding: 12px;
}

.qr-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  justify-content: center;
}

.qr-btn {
  width: auto;
  min-height: 34px;
  padding: 0 12px;
  font-size: 0.8rem;
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.qr-tip {
  font-size: 0.76rem;
  font-weight: 700;
  color: var(--primary);
}
</style>

