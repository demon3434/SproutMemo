import { ref } from 'vue';
import { api } from '../services/api.js';

const roles = ref([]);
const loaded = ref(false);
let pendingLoadPromise = null;

const COLOR_TOKEN_VAR_MAP = {
  ink: 'var(--color-ink)',
  muted: 'var(--color-muted)',
  accent: 'var(--color-accent)',
  accentDeep: 'var(--color-accent-deep)',
  success: 'var(--color-success)',
  danger: 'var(--color-danger)',
  warning: 'var(--color-warning)'
};

export function resolveRoleColorVar(colorToken) {
  return COLOR_TOKEN_VAR_MAP[colorToken] || 'var(--color-ink)';
}

export async function loadAttachmentRoles(force = false) {
  if (loaded.value && !force && roles.value.length > 0) {
    return roles.value;
  }
  if (pendingLoadPromise && !force) {
    return pendingLoadPromise;
  }
  pendingLoadPromise = (async () => {
    try {
      const res = await api.get('/notes/attachment-roles');
      if (res.ok) {
        const json = await res.json();
        roles.value = json?.data?.items || [];
        loaded.value = true;
      }
    } catch (err) {
      console.error('Failed to load attachment roles:', err);
    } finally {
      pendingLoadPromise = null;
    }
    return roles.value;
  })();
  return pendingLoadPromise;
}

export function getDefaultRoleId(roleList = roles.value) {
  if (!roleList || roleList.length === 0) return null;
  const def = roleList.find(r => r.is_default);
  return def ? def.id : roleList[0].id;
}

export function getRoleById(roleId, fallbackRole = null, roleList = roles.value) {
  if (roleId !== null && roleId !== undefined && roleList?.length > 0) {
    const matched = roleList.find(r => r.id === roleId);
    if (matched) return matched;
  }
  if (fallbackRole) return fallbackRole;
  if (roleList && roleList.length > 0) {
    return roleList.find(r => r.is_default) || roleList[0];
  }
  return null;
}

export function getNextRoleId(currentRoleId, roleList = roles.value) {
  if (!roleList || roleList.length === 0) return currentRoleId ?? null;
  const idx = roleList.findIndex(r => r.id === currentRoleId);
  if (idx === -1) return roleList[0].id;
  return roleList[(idx + 1) % roleList.length].id;
}

export function partitionNoteAttachments(note, roleList = roles.value) {
  const attachments = note?.attachments || [];
  const answerText = (note?.answer_text || '').trim();

  const knownRolesById = new Map();
  (roleList || []).forEach(r => knownRolesById.set(r.id, r));
  attachments.forEach(att => {
    if (att.role && !knownRolesById.has(att.role.id)) {
      knownRolesById.set(att.role.id, att.role);
    }
  });

  const nonSpoilerAttachments = [];
  const spoilerBucketMap = new Map();

  for (const att of attachments) {
    const role = att.role || knownRolesById.get(att.role_id) || null;
    if (role && role.is_spoiler) {
      if (!spoilerBucketMap.has(role.id)) {
        spoilerBucketMap.set(role.id, { role, attachments: [], answerText: '' });
      }
      spoilerBucketMap.get(role.id).attachments.push(att);
    } else {
      nonSpoilerAttachments.push(att);
    }
  }

  const orderedSpoilerRoles = Array.from(knownRolesById.values())
    .filter(r => r.is_spoiler)
    .sort((a, b) => (a.sort_order - b.sort_order) || (a.id - b.id));

  const spoilerGroups = [];
  for (const sRole of orderedSpoilerRoles) {
    const bucket = spoilerBucketMap.get(sRole.id);
    if (bucket && bucket.attachments.length > 0) {
      spoilerGroups.push(bucket);
      spoilerBucketMap.delete(sRole.id);
    }
  }
  // Any remaining buckets whose role wasn't in orderedSpoilerRoles
  for (const bucket of spoilerBucketMap.values()) {
    spoilerGroups.push(bucket);
  }

  if (answerText) {
    if (spoilerGroups.length > 0) {
      spoilerGroups[spoilerGroups.length - 1].answerText = answerText;
    } else {
      const targetRole = orderedSpoilerRoles[orderedSpoilerRoles.length - 1] || null;
      if (targetRole) {
        spoilerGroups.push({
          role: targetRole,
          attachments: [],
          answerText
        });
      }
    }
  }

  return { nonSpoilerAttachments, spoilerGroups };
}

export function sortAttachmentsByRole(items, getRoleIdFn, roleList = roles.value) {
  if (!items || items.length <= 1 || !roleList || roleList.length === 0) {
    return items ? [...items] : [];
  }
  const defaultRole = roleList.find(r => r.is_default) || roleList[0];
  return items
    .map((item, idx) => {
      const roleId = getRoleIdFn ? getRoleIdFn(item) : item?.role_id;
      const role = (roleId !== null && roleId !== undefined ? roleList.find(r => r.id === roleId) : null) || defaultRole;
      return { item, idx, sortOrder: role?.sort_order ?? 999999, roleIdNum: role?.id ?? 999999 };
    })
    .sort((a, b) => (a.sortOrder - b.sortOrder) || (a.roleIdNum - b.roleIdNum) || (a.idx - b.idx))
    .map(entry => entry.item);
}

export function countNoteElements({ auxiliaryText = '', answerText = '', items = [], getRoleIdFn = null, roleList = roles.value }) {
  const defaultRole = (roleList || []).find(r => r.is_default) || (roleList || [])[0] || null;
  let questionMediaCount = 0;
  let answerMediaCount = 0;

  (items || []).forEach((item) => {
    const roleId = getRoleIdFn ? getRoleIdFn(item) : item?.role_id;
    const role = (roleId !== null && roleId !== undefined ? (roleList || []).find(r => r.id === roleId) : null)
      || item?.role
      || defaultRole;
    if (role && role.is_spoiler) {
      answerMediaCount += 1;
    } else {
      questionMediaCount += 1;
    }
  });

  const hasQuestionText = Boolean((auxiliaryText || '').trim());
  const hasAnswerText = Boolean((answerText || '').trim());
  return {
    hasQuestionText,
    hasAnswerText,
    questionMediaCount,
    answerMediaCount,
    questionTotal: (hasQuestionText ? 1 : 0) + questionMediaCount,
    answerTotal: (hasAnswerText ? 1 : 0) + answerMediaCount
  };
}

export function canSwitchAttachmentRole({ index, auxiliaryText = '', answerText = '', items = [], getRoleIdFn = null, roleList = roles.value }) {
  if (!roleList || roleList.length === 0 || index < 0 || index >= items.length) {
    return { allowed: true, nextRoleId: null, reason: '' };
  }
  const item = items[index];
  const currentRoleId = getRoleIdFn ? getRoleIdFn(item) : item?.role_id;
  const currentRole = getRoleById(currentRoleId, item?.role || null, roleList);
  const nextRoleId = getNextRoleId(currentRole?.id ?? currentRoleId, roleList);
  const nextRole = getRoleById(nextRoleId, null, roleList);

  if (!currentRole || !nextRole || currentRole.id === nextRole.id) {
    return { allowed: true, nextRoleId, reason: '' };
  }

  const counts = countNoteElements({ auxiliaryText, answerText, items, getRoleIdFn, roleList });
  if (!currentRole.is_spoiler && nextRole.is_spoiler) {
    if (!counts.hasQuestionText && counts.questionMediaCount <= 1) {
      return {
        allowed: false,
        nextRoleId: currentRole.id,
        reason: '至少保留一个题目内容（文字或附件），无法将最后一个题目附件转为答案'
      };
    }
  } else if (currentRole.is_spoiler && !nextRole.is_spoiler) {
    if (!counts.hasAnswerText && counts.answerMediaCount <= 1) {
      return {
        allowed: false,
        nextRoleId: currentRole.id,
        reason: '至少保留一个答案内容（文字或附件），无法将最后一个答案附件转为题目'
      };
    }
  }
  return { allowed: true, nextRoleId: nextRole.id, reason: '' };
}

export function validateNoteElementsIntegrity({ auxiliaryText = '', answerText = '', items = [], getRoleIdFn = null, roleList = roles.value }) {
  if (!roleList || roleList.length === 0) return '';
  const counts = countNoteElements({ auxiliaryText, answerText, items, getRoleIdFn, roleList });
  if (counts.questionTotal < 1) {
    return '请至少填写题目正文或添加一个题目附件';
  }
  if (counts.answerTotal < 1) {
    return '请至少填写答案解析或添加一个答案附件';
  }
  return '';
}

export function validateAttachmentsHaveNonSpoiler(items, getRoleIdFn, roleList = roles.value) {
  if (!items || items.length === 0 || !roleList || roleList.length === 0) return '';
  const defaultRole = roleList.find(r => r.is_default) || roleList[0];
  const hasNonSpoiler = items.some((item) => {
    const roleId = getRoleIdFn ? getRoleIdFn(item) : item?.role_id;
    const role = (roleId !== null && roleId !== undefined ? roleList.find(r => r.id === roleId) : null) || defaultRole;
    return role && !role.is_spoiler;
  });
  return hasNonSpoiler ? '' : '不能仅包含答案附件，请至少保留一个题目附件';
}

export function useAttachmentRoles() {
  return {
    attachmentRoles: roles,
    attachmentRolesLoaded: loaded,
    loadAttachmentRoles,
    getDefaultRoleId,
    getRoleById,
    getNextRoleId,
    resolveRoleColorVar,
    partitionNoteAttachments,
    sortAttachmentsByRole,
    countNoteElements,
    canSwitchAttachmentRole,
    validateNoteElementsIntegrity,
    validateAttachmentsHaveNonSpoiler
  };
}

