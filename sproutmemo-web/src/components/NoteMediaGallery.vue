<template>
  <div class="note-media-gallery">
    <div v-if="images.length > 0" class="gallery-block">
      <span class="sub-section-title">
        <AppIcon name="image" :size="14" />
        <span>图片列表 (共 {{ images.length }} 张{{ clickHint }})</span>
      </span>
      <div class="preview-images-grid">
        <div
          v-for="(img, idx) in images"
          :key="img.id || idx"
          class="img-thumb-card"
          @click="handleOpenImage(idx)"
        >
          <img :src="getAbsoluteUrl(img.storage_path)" alt="thumb" />
          <div v-if="showRoleBadge" class="thumb-role-corner">
            <AttachmentRolePill :role="getRoleById(img.role_id, img.role)" :compact="true" />
          </div>
          <div class="img-title-overlay" :title="img.title || img.original_name">
            {{ img.title || img.original_name }}
          </div>
        </div>
      </div>
    </div>

    <div v-if="audios.length > 0" class="gallery-block">
      <span class="sub-section-title">
        <AppIcon name="music" :size="14" />
        <span>录音附件 (共 {{ audios.length }} 个)</span>
      </span>
      <div class="media-players-list">
        <div v-for="(aud, idx) in audios" :key="aud.id || idx" class="audio-player-item">
          <div class="media-info-row">
            <span class="media-title-group">
              <AppIcon name="volume" :size="15" />
              <span class="media-filename" :title="aud.title || aud.original_name">
                {{ aud.title || aud.original_name }}
              </span>
            </span>
            <AttachmentRolePill
              v-if="showRoleBadge"
              :role="getRoleById(aud.role_id, aud.role)"
              :compact="true"
            />
          </div>
          <audio controls class="custom-audio" :src="getAbsoluteUrl(aud.storage_path)"></audio>
        </div>
      </div>
    </div>

    <div v-if="videos.length > 0" class="gallery-block">
      <span class="sub-section-title">
        <AppIcon name="video" :size="14" />
        <span>视频附件 (共 {{ videos.length }} 个)</span>
      </span>
      <div class="media-players-list">
        <div v-for="(vid, idx) in videos" :key="vid.id || idx" class="video-player-item">
          <div class="media-info-row">
            <span class="media-title-group">
              <AppIcon name="video" :size="14" />
              <span class="media-filename" :title="vid.title || vid.original_name">
                {{ vid.title || vid.original_name }}
              </span>
            </span>
            <AttachmentRolePill
              v-if="showRoleBadge"
              :role="getRoleById(vid.role_id, vid.role)"
              :compact="true"
            />
          </div>
          <video controls class="custom-video" :src="getAbsoluteUrl(vid.storage_path)"></video>
        </div>
      </div>
    </div>

    <div v-if="emptyText && images.length === 0 && audios.length === 0 && videos.length === 0" class="no-attachments-prompt">
      {{ emptyText }}
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue';
import AppIcon from './AppIcon.vue';
import AttachmentRolePill from './AttachmentRolePill.vue';
import { useAttachmentRoles } from '../composables/useAttachmentRoles.js';

const props = defineProps({
  attachments: { type: Array, default: () => [] },
  showRoleBadge: { type: Boolean, default: false },
  emptyText: { type: String, default: '' },
  clickHint: { type: String, default: '，点击进入大图预览' }
});

const emit = defineEmits(['open-image']);
const { getRoleById } = useAttachmentRoles();

const images = computed(() => (props.attachments || []).filter(a => a.file_type === 'IMAGE'));
const audios = computed(() => (props.attachments || []).filter(a => a.file_type === 'AUDIO'));
const videos = computed(() => (props.attachments || []).filter(a => a.file_type === 'VIDEO'));

function getAbsoluteUrl(relPath) {
  if (!relPath) return '';
  if (relPath.startsWith('http://') || relPath.startsWith('https://')) return relPath;
  const baseUrl = import.meta.env.VITE_API_URL || 'http://localhost:8000/api/v1';
  return `${baseUrl.replace('/api/v1', '')}/uploads/${relPath}`;
}

function handleOpenImage(index) {
  emit('open-image', { images: images.value, index });
}
</script>

<style scoped>
.note-media-gallery {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.sub-section-title {
  font-size: 12.5px;
  font-weight: 700;
  color: var(--text-muted);
  display: flex;
  align-items: center;
  gap: 5px;
  margin-bottom: 8px;
}

.preview-images-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(118px, 1fr));
  gap: 12px;
}

.img-thumb-card {
  aspect-ratio: 1;
  border-radius: 14px;
  overflow: hidden;
  padding: 5px;
  border: 2px solid var(--color-rule, var(--border));
  background: var(--color-card, var(--bg-card));
  box-shadow: 0 3px 0 0 var(--color-edge);
  cursor: pointer;
  position: relative;
  transition: transform var(--dur-micro, 120ms) var(--ease-snap, ease), border-color var(--dur-micro, 120ms) ease;
}

.img-thumb-card:hover {
  transform: translateY(-2px);
  border-color: var(--primary);
}

.img-thumb-card img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  border-radius: 9px;
}

.thumb-role-corner {
  position: absolute;
  top: 8px;
  left: 8px;
  z-index: 2;
}

.img-title-overlay {
  position: absolute;
  bottom: 5px;
  left: 5px;
  right: 5px;
  border-radius: 0 0 8px 8px;
  background: rgba(15, 23, 42, 0.72);
  color: #fff;
  font-size: 10.5px;
  padding: 3px 6px;
  text-align: center;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.media-players-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.audio-player-item,
.video-player-item {
  background: var(--color-paper, var(--bg-main));
  border: 1px solid var(--color-rule, var(--border));
  border-radius: 14px;
  padding: 10px 14px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.media-info-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.media-title-group {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.media-filename {
  font-size: 12.5px;
  font-weight: 700;
  color: var(--text-main);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.custom-audio {
  width: 100%;
  height: 34px;
}

.custom-video {
  width: 100%;
  border-radius: 10px;
  background: #000;
  max-height: 260px;
  object-fit: contain;
}

.no-attachments-prompt {
  color: var(--text-muted);
  font-size: 13px;
  font-style: italic;
}
</style>

