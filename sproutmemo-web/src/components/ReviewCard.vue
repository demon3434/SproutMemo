<template>
  <div class="review-card-container" v-if="note">
    <!-- 左右分栏布局 -->
    <div class="split-layout">
      
      <!-- 左栏：正文内容与多媒体附件区 (宽度 65%) -->
      <div class="layout-left-pane">
        <div class="pane-content-wrapper">
          <!-- 试卷来源及页码 -->
          <div class="source-header" v-if="sourceDisplayName">
            <span class="source-icon"><AppIcon name="book" :size="16" /></span>
            <span class="source-text">{{ sourceDisplayName }}</span>
            <span class="page-badge" v-if="note.page_number">P. {{ note.page_number }}</span>
          </div>

          <!-- 题目文本正文 -->
          <div class="problem-body" v-if="note.auxiliary_text">
            <div class="body-label">题目正文</div>
            <p class="body-text">{{ note.auxiliary_text }}</p>
          </div>

          <!-- 非剧透题目附件展示区 -->
          <div class="attachments-body" v-if="partitioned.nonSpoilerAttachments.length > 0">
            <div class="body-label" style="display:flex; align-items:center; gap:6px;">
              <AppIcon name="paperclip" :size="15" /> 题目多媒体附件：
            </div>
            <NoteMediaGallery
              :attachments="partitioned.nonSpoilerAttachments"
              :show-role-badge="partitioned.spoilerGroups.length > 0"
              @open-image="openScopedLightbox"
            />
          </div>

          <!-- 剧透分区（由维度表 is_spoiler 动态驱动，切题自动重封） -->
          <ReviewAnswerEnvelope
            v-for="group in partitioned.spoilerGroups"
            :key="group.role.id"
            :title="group.role.name"
            :color-token="group.role.color_token"
            :answer-text="group.answerText"
            :attachments="group.attachments"
            :expanded="Boolean(revealedRoleIds[group.role.id])"
            @toggle="toggleSpoilerGroup(group.role.id)"
            @open-image="openScopedLightbox"
          />
        </div>
      </div>

      <!-- 右栏：计时器、题号面包屑导航与回单卡片控制区 (宽度 35%) -->
      <div class="layout-right-pane">
        <!-- 进度与计时器汇总栏 -->
        <div class="summary-header">
          <div class="session-progress" style="display:flex; align-items:center; gap:6px;">
            <AppIcon name="target" :size="15" /> 复习进度: <strong>{{ completedCount }}</strong> / <strong>{{ totalCount }}</strong>
          </div>
          <div class="timer-display" :class="{ paused: isTimerPaused }">
            {{ formattedTime }}
          </div>
        </div>

        <!-- 题号面包屑数字导航栏 -->
        <div class="breadcrumbs-container">
          <div class="breadcrumb-label">题号快速切换</div>
          <div class="breadcrumb-tiles">
            <button
              v-for="(n, idx) in notesList"
              :key="n.id"
              :class="[
                'breadcrumb-tile', 
                { active: idx === currentIndex, completed: n.is_completed }
              ]"
              @click="emit('select-note', idx)"
            >
              {{ idx + 1 }}
              <span class="completed-dot" v-if="n.is_completed">✓</span>
            </button>
          </div>
        </div>

        <!-- 打卡控制回单卡片 -->
        <div class="feedback-card">
          <div class="feedback-title" style="display:flex; align-items:center; gap:6px;">
            <AppIcon name="pen" :size="15" /> 本次练习打卡回单 <span class="required-hint">(必选结果)</span>
          </div>

          <!-- 三选一反馈胶囊 -->
          <div class="outcomes-button-group">
            <button
              v-for="out in [...outcomes].reverse()"
              :key="out.code"
              class="outcome-btn-capsule"
              :class="{ selected: selectedOutcomeCode === out.code }"
              :style="{ '--btn-theme': out.color_hex }"
              @click="selectOutcome(out)"
            >
              {{ out.name }}
            </button>
          </div>

          <!-- 属性就地调整 -->
          <div class="controls-vertical-group">
            <div class="vertical-item">
              <label>掌握度修改</label>
              <div class="mastery-buttons-group">
                <button
                  type="button"
                  class="mastery-btn-item clueless"
                  :class="{ active: form.newMastery === 'CLUELESS' }"
                  @click="form.newMastery = 'CLUELESS'"
                >
                  <AppIcon name="mastery-clueless" :size="17" />
                  <span>完全不会</span>
                </button>
                <button
                  type="button"
                  class="mastery-btn-item partial"
                  :class="{ active: form.newMastery === 'PARTIAL' }"
                  @click="form.newMastery = 'PARTIAL'"
                >
                  <AppIcon name="mastery-partial" :size="17" />
                  <span>一知半解</span>
                </button>
                <button
                  type="button"
                  class="mastery-btn-item mastered"
                  :class="{ active: form.newMastery === 'MASTERED' }"
                  @click="form.newMastery = 'MASTERED'"
                >
                  <AppIcon name="mastery-mastered" :size="17" />
                  <span>熟练掌握</span>
                </button>
              </div>
            </div>

            <div class="vertical-item">
              <label>难度星级</label>
              <div class="star-rating-box" style="margin-top: 4px;" @mouseleave="hoverStars = 0">
                <span
                  v-for="star in 5"
                  :key="star"
                  class="star-item"
                  :class="{ filled: hoverStars > 0 ? star <= hoverStars : star <= form.newStars }"
                  @mouseenter="hoverStars = star"
                  @click="form.newStars = star"
                >
                  <AppIcon
                    :name="(hoverStars > 0 ? star <= hoverStars : star <= form.newStars) ? 'star-filled' : 'star-outline'"
                    :size="24"
                  />
                </span>
              </div>
            </div>

            <div class="form-group-toggle" style="padding: 8px 12px; margin-top: 2px;">
              <div class="toggle-info">
                <span class="toggle-title" style="font-size: 13px;">纳入复习题库</span>
                <span class="toggle-desc" style="font-size: 10.5px;">开启后自动加入复习推荐范围</span>
              </div>
              <label class="switch" style="width: 42px; height: 22px;">
                <input type="checkbox" v-model="isInReviewPool" />
                <span class="slider round" style="border-radius: 22px;"></span>
              </label>
            </div>
          </div>

          <!-- 确认提交并切题 -->
          <div class="submit-action-area">
            <button
              class="btn-action-submit"
              :disabled="!selectedOutcomeCode || submitting"
              @click="handleSubmit"
            >
              {{ submitting ? '正在提交...' : (isNoteCompletedAlready ? '更新打卡反馈' : (isLastItem ? '提交并完成复习' : '提交打卡，切下一题')) }}
            </button>
          </div>
        </div>
      </div>

    </div>

    <!-- 分区隔离的大图预览灯箱（题目图与答案图互不越界） -->
    <ImageLightbox
      :visible="lightboxIndex !== null"
      :images="lightboxImages"
      v-model:index="lightboxIndex"
      :is-edit-mode="false"
      @close="closeLightbox"
      @rotate-left="rotateLightboxImage(-90)"
      @rotate-right="rotateLightboxImage(90)"
    />
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted, onUnmounted, watch } from 'vue';
import ImageLightbox from './ImageLightbox.vue';
import AppIcon from './AppIcon.vue';
import NoteMediaGallery from './NoteMediaGallery.vue';
import ReviewAnswerEnvelope from './ReviewAnswerEnvelope.vue';
import { useAttachmentRoles } from '../composables/useAttachmentRoles.js';

const props = defineProps({
  note: { type: Object, required: true },
  currentIndex: { type: Number, default: 0 },
  totalCount: { type: Number, default: 1 },
  completedCount: { type: Number, default: 0 },
  notesList: { type: Array, default: () => [] },
  outcomes: { type: Array, default: () => [] },
  submitting: { type: Boolean, default: false }
});

const emit = defineEmits(['submit-item', 'select-note']);

// 秒表计时器
const seconds = ref(0);
let timerId = null;
const isTimerPaused = ref(false);

// 分区隔离大图灯箱 & 答案封签展开状态
const lightboxImages = ref([]);
const lightboxIndex = ref(null);
const revealedRoleIds = reactive({});

const { attachmentRoles, loadAttachmentRoles, partitionNoteAttachments } = useAttachmentRoles();

// 反馈表单
const selectedOutcomeCode = ref('');
const form = reactive({
  newMastery: 'PARTIAL',
  newStars: 1.0,
  excludeFromReview: false
});

const hoverStars = ref(0);
const isInReviewPool = computed({
  get() {
    return !form.excludeFromReview;
  },
  set(val) {
    form.excludeFromReview = !val;
  }
});

const isLastItem = computed(() => props.currentIndex >= props.totalCount - 1);
const isNoteCompletedAlready = computed(() => props.note?.is_completed || false);

const sourceDisplayName = computed(() => {
  if (!props.note) return '';
  return props.note.source_paper_name || props.note.question_source_name || '';
});

const formattedTime = computed(() => {
  const m = Math.floor(seconds.value / 60).toString().padStart(2, '0');
  const s = (seconds.value % 60).toString().padStart(2, '0');
  return `${m}:${s}`;
});

const partitioned = computed(() => {
  return partitionNoteAttachments(props.note, attachmentRoles.value);
});

function toggleSpoilerGroup(roleId) {
  revealedRoleIds[roleId] = !revealedRoleIds[roleId];
}

function initCard() {
  seconds.value = 0;
  startTimer();
  Object.keys(revealedRoleIds).forEach(k => delete revealedRoleIds[k]);
  closeLightbox();

  if (props.note) {
    form.newMastery = props.note.mastery_level || 'PARTIAL';
    form.newStars = Number(props.note.difficulty_stars) || 1.0;
    form.excludeFromReview = Boolean(props.note.exclude_from_review);
    
    // 如果已经答过卡，回显当时的打卡反馈
    if (props.note.is_completed && props.note.review_log) {
      selectedOutcomeCode.value = props.note.review_log.outcome_code;
      form.newMastery = props.note.review_log.new_mastery;
      form.newStars = Number(props.note.review_log.new_stars);
    } else {
      selectedOutcomeCode.value = '';
    }
  }
}

watch(() => props.note?.id, () => {
  initCard();
});

onMounted(() => {
  loadAttachmentRoles();
  initCard();
  document.addEventListener('visibilitychange', handleVisibilityChange);
});

onUnmounted(() => {
  stopTimer();
  document.removeEventListener('visibilitychange', handleVisibilityChange);
});

function startTimer() {
  stopTimer();
  timerId = setInterval(() => {
    seconds.value++;
  }, 1000);
}

function stopTimer() {
  if (timerId) {
    clearInterval(timerId);
    timerId = null;
  }
}

function handleVisibilityChange() {
  if (document.hidden) {
    isTimerPaused.value = true;
    stopTimer();
  } else {
    isTimerPaused.value = false;
    startTimer();
  }
}

function selectOutcome(out) {
  selectedOutcomeCode.value = out.code;
  if (out.suggested_mastery) {
    form.newMastery = out.suggested_mastery;
  }
}

function openScopedLightbox({ images, index }) {
  lightboxImages.value = (images || []).map(img => ({ ...img, rotation: 0 }));
  lightboxIndex.value = index;
}

function closeLightbox() {
  lightboxIndex.value = null;
  lightboxImages.value = [];
}

function rotateLightboxImage(deltaAngle) {
  const idx = lightboxIndex.value;
  if (idx === null || !lightboxImages.value[idx]) return;
  lightboxImages.value[idx].rotation = ((lightboxImages.value[idx].rotation || 0) + deltaAngle) % 360;
}

function handleSubmit() {
  if (!selectedOutcomeCode.value) return;

  emit('submit-item', {
    noteId: props.note.id,
    durationSeconds: seconds.value,
    outcomeCode: selectedOutcomeCode.value,
    newMastery: form.newMastery,
    newStars: form.newStars,
    excludeFromReview: form.excludeFromReview,
    sequenceIndex: props.currentIndex + 1
  });
}
</script>

<style scoped src='./ReviewCard.css'></style>
