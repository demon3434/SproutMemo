<template>
  <div ref="rootRef" class="answer-envelope" :style="envelopeStyle">
    <div v-if="!expanded" class="envelope-sealed">
      <div class="sealed-meta">
        <div class="sealed-title-row">
          <span class="sealed-lock-badge">
            <AppIcon name="lock" :size="15" />
          </span>
          <span class="sealed-title">{{ title }}已折叠</span>
        </div>
        <div class="sealed-summary-chips" v-if="summaryChips.length > 0">
          <span v-for="chip in summaryChips" :key="chip" class="summary-chip">
            {{ chip }}
          </span>
        </div>
      </div>

      <button type="button" class="btn-reveal-envelope" @click="$emit('toggle')">
        <AppIcon name="eye" :size="16" />
        <span>揭晓{{ title }}</span>
      </button>
    </div>

    <div v-else class="envelope-unfolded">
      <div ref="headerRef" class="unfolded-header">
        <div class="unfolded-title-row">
          <span class="unfolded-dot"></span>
          <span class="unfolded-title">{{ title }}</span>
        </div>
        <button type="button" class="btn-collapse-envelope" @click="$emit('toggle')">
          <AppIcon name="eye-off" :size="15" />
          <span>收起{{ title }}</span>
        </button>
      </div>

      <div v-if="answerText" class="answer-text-card">
        <p class="answer-text-content">{{ answerText }}</p>
      </div>

      <NoteMediaGallery
        v-if="attachments.length > 0"
        :attachments="attachments"
        @open-image="$emit('open-image', $event)"
      />

      <div class="floating-collapse-anchor">
        <Transition name="floating-pill">
          <button
            v-if="showFloatingCollapse"
            type="button"
            class="btn-floating-collapse"
            @click="handleCollapseAndScroll"
          >
            <AppIcon name="eye-off" :size="15" />
            <span>收起{{ title }}</span>
            <AppIcon name="chevron-up" :size="15" />
          </button>
        </Transition>
      </div>

      <div ref="footerRef" class="unfolded-footer">
        <button type="button" class="btn-collapse-footer" @click="handleCollapseAndScroll">
          <AppIcon name="eye-off" :size="15" />
          <span>收起{{ title }}</span>
          <AppIcon name="chevron-up" :size="15" />
        </button>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import AppIcon from './AppIcon.vue';
import NoteMediaGallery from './NoteMediaGallery.vue';
import { resolveRoleColorVar } from '../composables/useAttachmentRoles.js';

const props = defineProps({
  title: { type: String, required: true },
  colorToken: { type: String, default: 'success' },
  answerText: { type: String, default: '' },
  attachments: { type: Array, default: () => [] },
  expanded: { type: Boolean, default: false }
});

const emit = defineEmits(['toggle', 'open-image']);

const rootRef = ref(null);
const headerRef = ref(null);
const footerRef = ref(null);
const isHeaderAboveViewport = ref(false);
const isFooterBelowViewport = ref(false);

let headerObserver = null;
let footerObserver = null;

const envelopeStyle = computed(() => ({
  '--env-accent': resolveRoleColorVar(props.colorToken)
}));

const showFloatingCollapse = computed(() => {
  return props.expanded && isHeaderAboveViewport.value && isFooterBelowViewport.value;
});

const summaryChips = computed(() => {
  const chips = [];
  if (props.answerText && props.answerText.trim()) {
    chips.push('文字解析');
  }
  const list = props.attachments || [];
  const imgCount = list.filter(a => a.file_type === 'IMAGE').length;
  const audCount = list.filter(a => a.file_type === 'AUDIO').length;
  const vidCount = list.filter(a => a.file_type === 'VIDEO').length;
  if (imgCount > 0) chips.push(`${imgCount} 张图片`);
  if (audCount > 0) chips.push(`${audCount} 段录音`);
  if (vidCount > 0) chips.push(`${vidCount} 个视频`);
  return chips;
});

function findScrollParent(el) {
  let cur = el?.parentElement || null;
  while (cur && cur !== document.body && cur !== document.documentElement) {
    const oy = window.getComputedStyle(cur).overflowY;
    if (oy === 'auto' || oy === 'scroll' || oy === 'overlay') {
      return cur;
    }
    cur = cur.parentElement;
  }
  return null;
}

function cleanupObservers() {
  if (headerObserver) {
    headerObserver.disconnect();
    headerObserver = null;
  }
  if (footerObserver) {
    footerObserver.disconnect();
    footerObserver = null;
  }
  isHeaderAboveViewport.value = false;
  isFooterBelowViewport.value = false;
}

function setupObservers() {
  cleanupObservers();
  if (!props.expanded || !headerRef.value || !footerRef.value) return;
  if (typeof IntersectionObserver === 'undefined') return;

  const scrollParent = findScrollParent(rootRef.value);
  const options = { root: scrollParent, threshold: 0.05 };

  headerObserver = new IntersectionObserver((entries) => {
    const entry = entries[0];
    if (!entry) return;
    const rootTop = entry.rootBounds ? entry.rootBounds.top : 0;
    isHeaderAboveViewport.value = !entry.isIntersecting && entry.boundingClientRect.bottom <= rootTop + 8;
  }, options);
  headerObserver.observe(headerRef.value);

  footerObserver = new IntersectionObserver((entries) => {
    const entry = entries[0];
    if (!entry) return;
    const rootBottom = entry.rootBounds ? entry.rootBounds.bottom : window.innerHeight;
    isFooterBelowViewport.value = !entry.isIntersecting && entry.boundingClientRect.top >= rootBottom - 8;
  }, options);
  footerObserver.observe(footerRef.value);
}

function handleCollapseAndScroll() {
  const scrollParent = findScrollParent(rootRef.value);
  emit('toggle');
  nextTick(() => {
    const el = rootRef.value;
    if (!el) return;
    if (scrollParent) {
      const parentRect = scrollParent.getBoundingClientRect();
      const elRect = el.getBoundingClientRect();
      if (elRect.top < parentRect.top + 16) {
        const targetTop = scrollParent.scrollTop + (elRect.top - parentRect.top) - 16;
        scrollParent.scrollTo({
          top: Math.max(0, targetTop),
          behavior: 'smooth'
        });
      }
    } else {
      const rect = el.getBoundingClientRect();
      if (rect.top < 16) {
        el.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
      }
    }
  });
}

watch(
  () => props.expanded,
  (val) => {
    if (val) {
      nextTick(() => setupObservers());
    } else {
      cleanupObservers();
    }
  },
  { immediate: true }
);

onMounted(() => {
  if (props.expanded) {
    nextTick(() => setupObservers());
  }
});

onBeforeUnmount(() => {
  cleanupObservers();
});
</script>

<style scoped>
.answer-envelope {
  margin-top: 4px;
}

.envelope-sealed {
  background: var(--color-paper-3, #eae3d2);
  border: 2px dashed var(--color-edge, #cfc4ac);
  border-radius: var(--radius-stock, 16px);
  padding: 18px 20px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
}

.sealed-meta {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.sealed-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.sealed-lock-badge {
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: color-mix(in srgb, var(--env-accent) 14%, var(--color-card, #fefdf9));
  color: var(--env-accent);
  border: 1.5px solid color-mix(in srgb, var(--env-accent) 45%, transparent);
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.sealed-title {
  font-size: 14.5px;
  font-weight: 800;
  color: var(--color-ink, var(--text-main));
}

.sealed-summary-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.summary-chip {
  font-size: 12px;
  font-weight: 700;
  color: var(--color-muted, var(--text-muted));
  background: var(--color-card, var(--bg-card));
  border: 1px solid var(--color-rule, var(--border));
  border-radius: 999px;
  padding: 2px 10px;
}

.btn-reveal-envelope {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  min-height: 42px;
  padding: 0 18px;
  border-radius: var(--radius-stock, 14px);
  background: var(--color-accent);
  color: var(--color-accent-ink, #fefdf9);
  border: 1px solid var(--color-accent-deep);
  box-shadow: 0 3px 0 0 var(--color-accent-deep);
  font-size: 13.5px;
  font-weight: 800;
  cursor: pointer;
  transition: transform var(--dur-micro, 120ms) var(--ease-spring, ease), box-shadow var(--dur-micro, 120ms) ease;
}

.btn-reveal-envelope:hover {
  transform: translateY(-1px);
}

.btn-reveal-envelope:active {
  transform: translateY(2px);
  box-shadow: 0 1px 0 0 var(--color-accent-deep);
}

.envelope-unfolded {
  background: var(--color-card, var(--bg-card));
  border: 1.5px solid var(--color-rule, var(--border));
  border-left: 5px solid var(--env-accent);
  border-radius: var(--radius-stock, 16px);
  padding: 16px 18px;
  box-shadow: 0 3px 0 0 var(--color-edge);
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.unfolded-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.unfolded-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.unfolded-dot {
  width: 9px;
  height: 9px;
  border-radius: 50%;
  background: var(--env-accent);
}

.unfolded-title {
  font-size: 14.5px;
  font-weight: 800;
  color: var(--env-accent);
}

.btn-collapse-envelope {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 6px 14px;
  border-radius: 999px;
  background: color-mix(in srgb, var(--env-accent) 14%, var(--color-card, #fefdf9));
  color: var(--env-accent);
  border: 1.5px solid color-mix(in srgb, var(--env-accent) 70%, transparent);
  font-size: 13px;
  font-weight: 800;
  cursor: pointer;
  transition: transform var(--dur-micro, 120ms) ease, background var(--dur-micro, 120ms) ease;
}

.btn-collapse-envelope:hover {
  transform: translateY(-1px);
  background: color-mix(in srgb, var(--env-accent) 20%, var(--color-card, #fefdf9));
}

.btn-collapse-envelope:active {
  transform: translateY(1px);
}

.answer-text-card {
  background-color: var(--color-paper, var(--bg-main));
  background-image: repeating-linear-gradient(
    to bottom,
    transparent 0px,
    transparent 29px,
    var(--color-rule, var(--border)) 29px,
    var(--color-rule, var(--border)) 30px
  );
  background-origin: content-box;
  border: 1px solid var(--color-rule, var(--border));
  border-radius: 12px;
  padding: 12px 16px;
}

.answer-text-content {
  margin: 0;
  font-size: 15px;
  line-height: 30px;
  color: var(--color-ink, var(--text-main));
  white-space: pre-wrap;
  word-break: break-word;
}

.floating-collapse-anchor {
  position: sticky;
  bottom: 14px;
  height: 0;
  margin-top: -14px;
  overflow: visible;
  display: flex;
  justify-content: flex-end;
  align-items: flex-end;
  pointer-events: none;
  z-index: 20;
}

.btn-floating-collapse {
  pointer-events: auto;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 9px 16px;
  border-radius: 999px;
  background: var(--env-accent);
  color: #fefdf9;
  border: 1.5px solid rgba(254, 253, 249, 0.88);
  box-shadow: 0 6px 16px rgba(27, 36, 50, 0.22);
  font-size: 13.5px;
  font-weight: 800;
  cursor: pointer;
  transition: transform var(--dur-micro, 120ms) ease, filter var(--dur-micro, 120ms) ease;
}

.btn-floating-collapse:hover {
  transform: translateY(-1px);
  filter: brightness(1.04);
}

.btn-floating-collapse:active {
  transform: translateY(1px);
}

.floating-pill-enter-active,
.floating-pill-leave-active {
  transition: opacity 0.18s ease, transform 0.2s ease;
}

.floating-pill-enter-from,
.floating-pill-leave-to {
  opacity: 0;
  transform: translateY(8px);
}

.unfolded-footer {
  border-top: 1.5px dashed var(--color-edge, #cfc4ac);
  padding-top: 12px;
}

.btn-collapse-footer {
  width: 100%;
  min-height: 42px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  padding: 8px 16px;
  border-radius: var(--radius-stock, 12px);
  background: color-mix(in srgb, var(--env-accent) 14%, var(--color-card, #fefdf9));
  color: var(--env-accent);
  border: 1.5px solid color-mix(in srgb, var(--env-accent) 75%, transparent);
  box-shadow: 0 2px 0 0 color-mix(in srgb, var(--env-accent) 32%, transparent);
  font-size: 13.5px;
  font-weight: 800;
  cursor: pointer;
  transition: transform var(--dur-micro, 120ms) ease, background var(--dur-micro, 120ms) ease, box-shadow var(--dur-micro, 120ms) ease;
}

.btn-collapse-footer:hover {
  transform: translateY(-1px);
  background: color-mix(in srgb, var(--env-accent) 20%, var(--color-card, #fefdf9));
}

.btn-collapse-footer:active {
  transform: translateY(1px);
  box-shadow: 0 1px 0 0 color-mix(in srgb, var(--env-accent) 32%, transparent);
}
</style>

