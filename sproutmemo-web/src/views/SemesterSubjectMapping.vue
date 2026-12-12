<template>
  <div class="mapping-page">
    <!-- Stage Index Tabs Navigation (connected to book sheet below) -->
    <div class="notebook-tabs" role="tablist">
      <button
        v-for="stage in activeStages"
        :key="stage.id"
        role="tab"
        :aria-selected="activeStageId === stage.id"
        @click="activeStageId = stage.id"
        class="tab-btn"
        :class="{ active: activeStageId === stage.id }"
      >
        <span>{{ stage.name }} 阶段</span>
        <span class="tab-count">{{ getSemesterCountForStage(stage.id) }}</span>
      </button>
    </div>

    <!-- Connected Notebook Book Page -->
    <section class="notebook-sheet">
      <header v-if="activeStageId" class="sheet-header">
        <div class="sheet-title">
          <span class="sheet-stage-badge">{{ activeStageName }}阶段</span>
          <span class="sheet-subtitle">学期与学科关联目录</span>
        </div>
        <div class="sheet-stats">
          共 <strong>{{ activeStageSemesters.length }}</strong> 个学期 · 已关联 <strong>{{ activeStageMappingCount }}</strong> 项学科
        </div>
      </header>

      <div class="grid-container">
        <div v-if="!activeStageId" class="sheet-empty">
          暂无可用的学习阶段数据。
        </div>
        <div v-else-if="activeStageSemesters.length === 0" class="sheet-empty">
          该阶段下暂未配置学期名录。请先在“学期管理”中配置。
        </div>
        <div v-else class="semesters-grid">
          <div
            v-for="sem in activeStageSemesters"
            :key="sem.id"
            class="semester-card"
          >
            <!-- Card Header -->
            <div class="card-header">
              <span class="card-title">{{ formatSemesterName(sem.name) }}</span>
              <span
                class="badge"
                :style="{
                  backgroundColor: sem.is_active ? 'var(--primary-light)' : '#fee2e2',
                  color: sem.is_active ? 'var(--primary)' : '#991b1b'
                }"
              >
                {{ sem.is_active ? '在用' : '停用' }}
              </span>
            </div>

            <!-- Subject Rows -->
            <div class="subjects-list">
              <div v-if="getMappingsForSemester(sem.id).length === 0" class="empty-hint">
                暂未关联任何学科
              </div>
              <div
                v-for="(mapping, idx) in getMappingsForSemester(sem.id)"
                :key="mapping.id"
                class="mapping-row"
                :style="{ opacity: mapping.is_active ? 1 : 0.6 }"
              >
                <div class="mapping-left">
                  <span class="status-dot" :class="{ active: mapping.is_active }"></span>
                  <span class="subject-name">{{ mapping.subject?.subject_name }}</span>
                  <span v-if="!mapping.is_active" class="inactive-tag">停用</span>
                </div>
                <div class="row-actions">
                  <button
                    class="btn-arrow"
                    :disabled="idx === 0"
                    @click="handleMove(mapping, 'up')"
                    title="上移"
                  >▲</button>
                  <button
                    class="btn-arrow"
                    :disabled="idx === getMappingsForSemester(sem.id).length - 1"
                    @click="handleMove(mapping, 'down')"
                    title="下移"
                  >▼</button>
                  <button
                    class="btn-icon-sub"
                    @click="handleToggleActive(mapping)"
                    :title="mapping.is_active ? '停用' : '启用'"
                  >
                    {{ mapping.is_active ? '停用' : '启用' }}
                  </button>
                  <button class="btn-icon-sub danger" @click="handleDelete(mapping)" title="删除关联">
                    删除
                  </button>
                </div>
              </div>
            </div>

            <!-- Footer: Add New Association -->
            <div class="card-footer">
              <button
                v-if="!showAddMode[sem.id]"
                @click="enterAddMode(sem.id)"
                class="btn-add"
              >
                ＋ 关联新学科
              </button>
              <div v-else class="add-panel">
                <div class="add-panel-title">选择需要关联的学科：</div>
                <div v-if="getAvailableSubjects(sem.id).length === 0" class="empty-hint empty-inline">
                  所有学科均已关联
                </div>
                <div v-else class="checkbox-list">
                  <label
                    v-for="sub in getAvailableSubjects(sem.id)"
                    :key="sub.id"
                    class="checkbox-item"
                  >
                    <input type="checkbox" :value="sub.id" v-model="selectedSubjectsToAdd[sem.id]" />
                    {{ sub.subject_name }}
                  </label>
                </div>
                <div class="add-panel-actions">
                  <button
                    @click="saveAssociations(sem.id)"
                    class="btn btn-primary btn-mini"
                    :disabled="!selectedSubjectsToAdd[sem.id] || selectedSubjectsToAdd[sem.id].length === 0"
                  >保存</button>
                  <button
                    @click="cancelAddMode(sem.id)"
                    class="btn btn-secondary btn-mini"
                  >取消</button>
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </section>
  </div>
</template>

<script setup>
import { ref, onMounted, computed, reactive } from 'vue';
import { api } from '../services/api.js';
import { showAlert, showConfirm } from '../services/dialog.js';

const stagesList = ref([]);
const semestersList = ref([]);
const subjectsList = ref([]);
const mappingsList = ref([]);
const activeStageId = ref('');
const showAddMode = ref({});
const selectedSubjectsToAdd = reactive({});

const activeStages = computed(() =>
  stagesList.value.filter(s => s.is_active)
);

const activeStageName = computed(() =>
  stagesList.value.find(s => s.id === activeStageId.value)?.name || ''
);

const activeStageSemesters = computed(() =>
  semestersList.value.filter(s => s.stage_id === activeStageId.value)
);

const activeStageMappingCount = computed(() => {
  const semIds = new Set(activeStageSemesters.value.map(s => s.id));
  return mappingsList.value.filter(m => semIds.has(m.semester_id)).length;
});

function getSemesterCountForStage(stageId) {
  return semestersList.value.filter(s => s.stage_id === stageId).length;
}

async function fetchStages() {
  try {
    const res = await api.get('/stages?only_active=false');
    if (res.ok) {
      stagesList.value = (await res.json()).data.items || [];
      if (!activeStageId.value) {
        const active = stagesList.value.find(s => s.is_active);
        if (active) activeStageId.value = active.id;
      }
    }
  } catch (err) { console.error(err); }
}

async function fetchSemesters() {
  try {
    const res = await api.get('/semesters?only_active=false');
    if (res.ok) semestersList.value = (await res.json()).data.items || [];
  } catch (err) { console.error(err); }
}

async function fetchSubjects() {
  try {
    const res = await api.get('/subjects?only_active=false');
    if (res.ok) subjectsList.value = (await res.json()).data.items || [];
  } catch (err) { console.error(err); }
}

async function fetchMappings() {
  try {
    const res = await api.get('/semester_settings/subjects?only_active=false');
    if (res.ok) mappingsList.value = (await res.json()).data.items || [];
  } catch (err) { console.error(err); }
}

function formatSemesterName(name) {
  const stage = stagesList.value.find(s => s.id === activeStageId.value);
  if (stage && name.startsWith(stage.name)) return name.slice(stage.name.length).trim();
  return name;
}

function getMappingsForSemester(semesterId) {
  return mappingsList.value
    .filter(m => m.semester_id === semesterId)
    .sort((a, b) => a.sort_order - b.sort_order);
}

function getAvailableSubjects(semesterId) {
  const mapped = new Set(getMappingsForSemester(semesterId).map(m => m.subject_id));
  return subjectsList.value.filter(s => s.is_active && !mapped.has(s.id));
}

function enterAddMode(semId) {
  showAddMode.value[semId] = true;
  selectedSubjectsToAdd[semId] = [];
}

function cancelAddMode(semId) {
  showAddMode.value[semId] = false;
  selectedSubjectsToAdd[semId] = [];
}

async function saveAssociations(semId) {
  const toAdd = selectedSubjectsToAdd[semId] || [];
  if (!toAdd.length) return;
  try {
    for (const subId of toAdd) {
      await api.post('/semester_settings/subjects', {
        semester_id: semId,
        subject_id: subId,
        is_active: true
      });
    }
    await fetchMappings();
    cancelAddMode(semId);
  } catch (err) {
    await showAlert('网络错误，部分学科关联失败');
  }
}

async function handleMove(mapping, direction) {
  try {
    const res = await api.post(`/semester_settings/subjects/${mapping.id}/move?direction=${direction}`, {});
    if (res.ok) await fetchMappings();
  } catch (err) { console.error(err); }
}

async function handleToggleActive(mapping) {
  try {
    const res = await api.put(`/semester_settings/subjects/${mapping.id}`, { is_active: !mapping.is_active });
    if (res.ok) await fetchMappings();
  } catch (err) { await showAlert('网络错误'); }
}

async function handleDelete(mapping) {
  const ok = await showConfirm(`确定要取消此学期与 "${mapping.subject?.subject_name}" 的关联吗？`);
  if (!ok) return;
  try {
    const res = await api.delete(`/semester_settings/subjects/${mapping.id}`);
    if (res.ok) await fetchMappings();
    else await showAlert((await res.json()).msg || '操作失败');
  } catch (err) { await showAlert('网络错误'); }
}

onMounted(() => {
  fetchStages();
  fetchSemesters();
  fetchSubjects();
  fetchMappings();
});
</script>

<style scoped src="./SemesterSubjectMapping.css"></style>
