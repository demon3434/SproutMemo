import { ref, onMounted, computed, inject, watch, onUnmounted } from 'vue';
import { api } from '../services/api.js';
import { showConfirm, showAlert } from '../services/dialog.js';
import { resolveChildCurrentSemester } from '../utils/semester.js';
import { createOutsideClickGuard } from '../composables/useBackdropClose.js';

export function useNoteList() {
  const currentUser = inject('currentUser');
  const activeChildId = inject('activeChildId');

  const currentStudentId = computed(() => {
    if (currentUser.value?.role === 'PARENT') {
      return activeChildId.value || '';
    }
    return currentUser.value?.id || '';
  });

  // ── 悬浮筛选层显示状态 ──
  const isFilterExpanded = ref(false);

  // ── 筛选下拉列表数据缓存 ──
  const activeStages = ref([]);
  const allSemesters = ref([]);
  const subjects = ref([]);
  const availableBooks = ref([]);
  const systemUnits = ref([]);
  const paperCategories = ref([]);

  // ── 筛选值绑定 ──
  const selectedStageId = ref('');
  const selectedSemesterId = ref('');
  const selectedSubjectId = ref('');
  const selectedMastery = ref('');
  const sourceType = ref('ALL');
  const selectedBookId = ref('');
  const selectedPaperCategory = ref('');
  const selectedUnitCode = ref('');
  const selectedDifficulty = ref('');
  const searchQuery = ref('');

  // ── 暂存筛选值绑定 ──
  const tempStageId = ref('');
  const tempSemesterId = ref('');
  const tempSubjectId = ref('');
  const tempUnitCode = ref('');
  const tempMastery = ref('');
  const tempDifficulty = ref('');
  const tempSourceType = ref('ALL');
  const tempBookId = ref('');
  const tempPaperCategory = ref('');

  // ── 分页状态 ──
  const currentPage = ref(1);
  const pageSize = ref(10);
  const totalItems = ref(0);
  const jumpPageInput = ref('');

  // ── 列表数据与加载状态 ──
  const notes = ref([]);
  const loading = ref(true);

  // ── 详情/编辑模态框状态 ──
  const detailModalVisible = ref(false);
  const activeNote = ref(null);
  const detailKey = ref(0);

  const filteredSemesters = computed(() => {
    if (!tempStageId.value) return allSemesters.value;
    return allSemesters.value.filter(sem => sem.stage_id === tempStageId.value);
  });

  const activeFilterCount = computed(() => {
    let count = 0;
    if (selectedStageId.value) count++;
    if (selectedSemesterId.value) count++;
    if (selectedSubjectId.value) count++;
    if (selectedMastery.value) count++;
    if (selectedUnitCode.value) count++;
    if (selectedDifficulty.value) count++;
    if (sourceType.value !== 'ALL') count++;
    if (selectedBookId.value || selectedPaperCategory.value) count++;
    return count;
  });

  const hasActiveFilters = computed(() => activeFilterCount.value > 0);
  const totalPages = computed(() => Math.ceil(totalItems.value / pageSize.value) || 1);

  async function loadFilters() {
    try {
      const stageRes = await api.get('/stages?only_active=true');
      if (stageRes.ok) activeStages.value = (await stageRes.json()).data.items || [];

      const semRes = await api.get('/semesters?only_active=true');
      if (semRes.ok) allSemesters.value = (await semRes.json()).data.items || [];

      const unitsRes = await api.get('/system/units');
      if (unitsRes.ok) systemUnits.value = (await unitsRes.json()).data.items || [];

      const catsRes = await api.get('/system/paper-categories');
      if (catsRes.ok) paperCategories.value = (await catsRes.json()).data.items || [];
    } catch (err) {
      console.error(err);
    }
  }

  async function fetchSubjectsForTemp({ preserveSelection = false } = {}) {
    subjects.value = [];
    if (!preserveSelection) {
      tempSubjectId.value = '';
      availableBooks.value = [];
      tempBookId.value = '';
    }

    if (!tempSemesterId.value) {
      try {
        const res = await api.get('/subjects?only_active=true');
        if (res.ok) {
          const items = (await res.json()).data.items || [];
          subjects.value = items.map(sub => ({
            subject_id: sub.id,
            subject: { subject_name: sub.subject_name }
          }));
        }
      } catch (err) {
        console.error(err);
      }
      return;
    }
    try {
      const res = await api.get(`/semester_settings/subjects?semester_id=${tempSemesterId.value}&only_active=true`);
      if (res.ok) subjects.value = (await res.json()).data.items || [];
    } catch (err) {
      console.error(err);
    }
  }

  async function fetchBooksForTemp({ preserveSelection = false } = {}) {
    availableBooks.value = [];
    if (!preserveSelection) {
      tempBookId.value = '';
    }

    if (!tempSemesterId.value || !tempSubjectId.value || !currentStudentId.value) return;
    try {
      const res = await api.get(`/source_books?student_id=${currentStudentId.value}&semester_id=${tempSemesterId.value}&subject_id=${tempSubjectId.value}&only_active=true&include_deleted=false`);
      if (res.ok) availableBooks.value = (await res.json()).data.items || [];
    } catch (err) {
      console.error(err);
    }
  }

  async function onTempStageChange() {
    tempSemesterId.value = '';
    tempSubjectId.value = '';
    tempBookId.value = '';
    availableBooks.value = [];
    await fetchSubjectsForTemp();
  }

  async function onTempSemesterChange() {
    tempSubjectId.value = '';
    tempBookId.value = '';
    availableBooks.value = [];
    subjects.value = [];
    await fetchSubjectsForTemp();
  }

  async function onTempSubjectChange() {
    tempBookId.value = '';
    availableBooks.value = [];
    await fetchBooksForTemp();
  }

  async function fetchNotes() {
    if (currentUser.value?.role === 'PARENT' && !currentStudentId.value) {
      notes.value = [];
      totalItems.value = 0;
      loading.value = false;
      return;
    }
    loading.value = true;
    try {
      let url = `/notes?student_id=${currentStudentId.value}&include_deleted=false`;
      url += `&page=${currentPage.value}&size=${pageSize.value}`;

      if (selectedSemesterId.value) url += `&semester_id=${selectedSemesterId.value}`;
      if (selectedSubjectId.value) url += `&subject_id=${selectedSubjectId.value}`;
      if (selectedMastery.value) url += `&mastery_level=${selectedMastery.value}`;
      if (selectedUnitCode.value) url += `&unit_code=${selectedUnitCode.value}`;
      if (selectedDifficulty.value) url += `&difficulty_stars=${selectedDifficulty.value}`;

      if (sourceType.value === 'BOOK') {
        url += `&source_type=BOOK`;
        if (selectedBookId.value) url += `&question_source_id=${selectedBookId.value}`;
      } else if (sourceType.value === 'PAPER') {
        url += `&source_type=PAPER`;
        if (selectedPaperCategory.value) url += `&paper_category=${selectedPaperCategory.value}`;
      }

      const res = await api.get(url);
      if (res.ok) {
        const responseData = await res.json();
        const rawItems = responseData.data.items || [];
        totalItems.value = responseData.data.total || 0;

        const query = searchQuery.value.trim();
        if (query) {
          notes.value = rawItems.filter(item =>
            (item.auxiliary_text && item.auxiliary_text.includes(query)) ||
            (item.source_paper_name && item.source_paper_name.includes(query)) ||
            (item.unit_name && item.unit_name.includes(query))
          );
        } else {
          notes.value = rawItems;
        }
      }
    } catch (err) {
      console.error(err);
    } finally {
      loading.value = false;
    }
  }

  const filterPairs = [
    [tempStageId, selectedStageId, ''],
    [tempSemesterId, selectedSemesterId, ''],
    [tempSubjectId, selectedSubjectId, ''],
    [tempUnitCode, selectedUnitCode, ''],
    [tempMastery, selectedMastery, ''],
    [tempDifficulty, selectedDifficulty, ''],
    [tempSourceType, sourceType, 'ALL'],
    [tempBookId, selectedBookId, ''],
    [tempPaperCategory, selectedPaperCategory, '']
  ];

  function clearFilterValues() {
    filterPairs.forEach(([tempRef, selectedRef, defaultVal]) => {
      tempRef.value = defaultVal;
      selectedRef.value = defaultVal;
    });
    searchQuery.value = '';
    subjects.value = [];
    availableBooks.value = [];
  }

  async function resolveTargetChildProfile() {
    if (currentUser.value?.role === 'STUDENT') {
      try {
        const meRes = await api.get('/auth/me');
        if (meRes.ok) {
          const meData = (await meRes.json()).data;
          if (meData) return meData;
        }
      } catch (err) {
        console.error(err);
      }
      return currentUser.value;
    }

    if (currentUser.value?.role === 'PARENT') {
      let list = currentUser.value?.bound_students || [];
      try {
        const childrenRes = await api.get('/parent/children');
        if (childrenRes.ok) {
          list = (await childrenRes.json()).data?.items || list;
        }
      } catch (err) {
        console.error(err);
      }
      if (!activeChildId.value && list.length > 0) {
        activeChildId.value = list[0].id;
      }
      return list.find(c => String(c.id) === String(activeChildId.value)) || list[0] || null;
    }

    return null;
  }

  async function applyDefaultChildFilters() {
    clearFilterValues();
    const targetChild = await resolveTargetChildProfile();
    const matchedSem = resolveChildCurrentSemester(allSemesters.value, targetChild);
    if (matchedSem) {
      selectedStageId.value = matchedSem.stage_id || '';
      tempStageId.value = matchedSem.stage_id || '';
      selectedSemesterId.value = matchedSem.id;
      tempSemesterId.value = matchedSem.id;
    }
    await fetchSubjectsForTemp();
  }

  async function toggleFilterCard() {
    if (!isFilterExpanded.value) {
      filterPairs.forEach(([tempRef, selectedRef]) => {
        tempRef.value = selectedRef.value;
      });
      isFilterExpanded.value = true;
      await fetchSubjectsForTemp({ preserveSelection: true });
      if (tempSemesterId.value && tempSubjectId.value) {
        await fetchBooksForTemp({ preserveSelection: true });
      } else {
        availableBooks.value = [];
      }
    } else {
      isFilterExpanded.value = false;
    }
  }

  async function resetFilters() {
    clearFilterValues();
    await fetchSubjectsForTemp();
    currentPage.value = 1;
    await fetchNotes();
  }

  function applyFilters() {
    filterPairs.forEach(([tempRef, selectedRef]) => {
      selectedRef.value = tempRef.value;
    });

    isFilterExpanded.value = false;
    currentPage.value = 1;
    fetchNotes();
  }

  function closeFilterPopover() {
    isFilterExpanded.value = false;
  }

  const filterOutsideGuard = createOutsideClickGuard(
    () => document.querySelector('.popover-filter-wrapper'),
    closeFilterPopover
  );

  let isInitialized = false;

  watch(currentStudentId, async (newVal, oldVal) => {
    if (isInitialized && newVal && newVal !== oldVal) {
      await applyDefaultChildFilters();
      currentPage.value = 1;
      await fetchNotes();
    }
  });

  watch(isFilterExpanded, (newVal) => {
    if (newVal) {
      filterOutsideGuard.attach();
    } else {
      filterOutsideGuard.detach();
    }
  });

  function prevPage() {
    if (currentPage.value > 1) {
      currentPage.value--;
      fetchNotes();
    }
  }

  function nextPage() {
    if (currentPage.value < totalPages.value) {
      currentPage.value++;
      fetchNotes();
    }
  }

  function selectPage(page) {
    currentPage.value = page;
    fetchNotes();
  }

  function handlePageSizeChange() {
    currentPage.value = 1;
    fetchNotes();
  }

  function handleJumpPage() {
    const p = parseInt(jumpPageInput.value);
    if (p >= 1 && p <= totalPages.value) {
      currentPage.value = p;
      fetchNotes();
      jumpPageInput.value = '';
    } else {
      showAlert(`请输入 1 到 ${totalPages.value} 之间的有效页码`);
    }
  }

  async function handleDelete(note) {
    const ok = await showConfirm(`确定要删除此习题笔记吗？`);
    if (!ok) return;
    try {
      const res = await api.delete(`/notes/${note.id}`);
      if (res.ok) {
        await fetchNotes();
      } else {
        await showAlert('删除失败');
      }
    } catch (err) {
      console.error(err);
    }
  }

  function openDetail(note) {
    activeNote.value = note;
    detailKey.value += 1;
    detailModalVisible.value = true;
  }

  function closeDetail() {
    detailModalVisible.value = false;
  }

  async function refreshDetailAndList() {
    if (activeNote.value) {
      try {
        const res = await api.get(`/notes/${activeNote.value.id}`);
        if (res.ok) activeNote.value = (await res.json()).data;
      } catch (err) {
        console.error(err);
      }
    }
    await fetchNotes();
  }

  onMounted(async () => {
    await loadFilters();
    await applyDefaultChildFilters();
    isInitialized = true;
    await fetchNotes();
  });

  onUnmounted(() => {
    filterOutsideGuard.detach();
  });

  return {
    currentUser,
    activeChildId,
    isFilterExpanded,
    activeStages,
    subjects,
    availableBooks,
    systemUnits,
    paperCategories,
    searchQuery,
    tempStageId,
    tempSemesterId,
    tempSubjectId,
    tempUnitCode,
    tempMastery,
    tempDifficulty,
    tempSourceType,
    tempBookId,
    tempPaperCategory,
    currentPage,
    pageSize,
    totalItems,
    jumpPageInput,
    notes,
    loading,
    detailModalVisible,
    activeNote,
    detailKey,
    filteredSemesters,
    activeFilterCount,
    hasActiveFilters,
    totalPages,
    onTempStageChange,
    onTempSemesterChange,
    onTempSubjectChange,
    fetchNotes,
    toggleFilterCard,
    resetFilters,
    applyFilters,
    prevPage,
    nextPage,
    selectPage,
    handlePageSizeChange,
    handleJumpPage,
    handleDelete,
    openDetail,
    closeDetail,
    refreshDetailAndList
  };
}

