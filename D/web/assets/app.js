'use strict';

/* =========================================================
   团播账号管理系统 · 前端逻辑（无框架、无构建）
   ========================================================= */

const $ = (sel, root = document) => root.querySelector(sel);
const $$ = (sel, root = document) => Array.from(root.querySelectorAll(sel));

// 只有「已注销」才有剩余注销倒计时；「待注销」只是待办状态
const DEREG_STATUSES = ['deleted'];
// 账号注销列表同时展示待注销与已注销
const DEREG_LIST_STATUSES = ['wait_del', 'deleted'];
const REG_STATUSES = ['new', 'wait_reg'];

const state = {
  token: localStorage.getItem('tb_token') || '',
  user: null,
  meta: { title: '团播账号管理系统', version: '', teams: [], hosts: [], sources: [], statuses: [] },
  statusMap: {},
  todos: [],
  view: 'accounts',
  recordTab: 'all',
  filters: { cardNo: '', ownerName: '', realName: '', team: '', status: '' },
  page: 1,
  pageSize: Number(localStorage.getItem('tb_pageSize') || 50),
  total: 0,
  list: [],
  selected: new Set(),
  tintCard: localStorage.getItem('tb_tintCard2') !== '0',
  tintDy: localStorage.getItem('tb_tintDy2') !== '0',
  loading: false,
  statusTints: (() => { try { return JSON.parse(localStorage.getItem('tb_statusTints1') || '{}') || {}; } catch (e) { return {}; } })(),
  modalStack: [],
  logs: { type: 'all', keyword: '', page: 1, pageSize: 20, total: 0, list: [] },
  dereg: { page: 1, pageSize: 20, total: 0, list: [], keyword: '' },
  reg: { page: 1, pageSize: 20, total: 0, list: [], keyword: '' },
};

/* ---------------- 基础工具 ---------------- */

// 号卡实名人：库里存纯姓名，界面和导出统一带【名下】
function cleanOwnerName(name) {
  let s = (name || '').trim();
  for (;;) {
    if (s.endsWith('【名下】')) { s = s.slice(0, -4).trim(); continue; }
    if (s.endsWith('名下')) { s = s.slice(0, -2).trim(); continue; }
    break;
  }
  return s;
}

function ownerText(name) {
  const s = cleanOwnerName(name);
  return s ? `${s}【名下】` : '';
}

function esc(v) {
  return String(v == null ? '' : v).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
}

function icon(name) {
  return `<svg class="i"><use href="#i-${name}"/></svg>`;
}

function hexToRgb(hex) {
  const m = /^#?([a-f\d]{2})([a-f\d]{2})([a-f\d]{2})$/i.exec(hex || '');
  return m ? `${parseInt(m[1], 16)}, ${parseInt(m[2], 16)}, ${parseInt(m[3], 16)}` : '148, 163, 184';
}

// 浅色主题下把状态色压深一点做文字色，保证白底可读
function shadeHex(hex, ratio = 0.42) {
  const m = /^#?([a-f\d]{2})([a-f\d]{2})([a-f\d]{2})$/i.exec(hex || '');
  if (!m) return '#475569';
  const base = [parseInt(m[1], 16), parseInt(m[2], 16), parseInt(m[3], 16)];
  const target = [15, 23, 42];
  const out = base.map((v, i) => Math.round(v * (1 - ratio) + target[i] * ratio));
  return '#' + out.map((v) => v.toString(16).padStart(2, '0')).join('');
}

function isDarkTheme() {
  return document.documentElement.dataset.theme !== 'light';
}

// 状态文字色：浅色模式压深，深色模式直接用原色（都保证可读）
function themeInk(hex) {
  return isDarkTheme() ? (hex || '#94a3b8') : shadeHex(hex);
}

// 团队名 / 主持人：相同文字用同一个字体颜色（换行、翻页、主题切换都保持一致）
const TAG_COLORS_LIGHT = ['#1d4ed8', '#7e22ce', '#be123c', '#b45309', '#0f766e', '#4338ca', '#a21caf', '#c2410c', '#0369a1', '#15803d', '#a16207', '#9f1239'];
const TAG_COLORS_DARK = ['#7aa2ff', '#c084fc', '#fb7185', '#fbbf24', '#34d399', '#a5b4fc', '#f472b6', '#fb923c', '#38bdf8', '#4ade80', '#facc15', '#fda4af'];

function tagColor(value) {
  const s = (value || '').trim();
  if (!s) return '';
  let h = 0;
  for (let i = 0; i < s.length; i++) h = (h * 31 + s.charCodeAt(i)) >>> 0;
  const palette = isDarkTheme() ? TAG_COLORS_DARK : TAG_COLORS_LIGHT;
  return palette[h % palette.length];
}

function updateThemeButtons() {
  const dark = isDarkTheme();
  $$('#btn-theme, #btn-theme-login').forEach((btn) => {
    btn.innerHTML = dark ? icon('sun') : icon('moon');
    btn.title = dark ? '切换到浅色模式' : '切换到深色模式';
  });
}

async function toggleTheme() {
  const next = isDarkTheme() ? 'light' : 'dark';
  document.documentElement.dataset.theme = next;
  try { localStorage.setItem('tb_theme', next); } catch (e) { /* 忽略 */ }
  updateThemeButtons();
  if (state.token && !$('#app-view').classList.contains('hidden')) await reloadCurrent();
}

function defaultTintAlpha() {
  return isDarkTheme() ? 0.14 : 0.07;
}

// 每个状态的抖音信息列底色：颜色 + 深浅（用户可自定义，记在浏览器）
function statusTint(status) {
  const st = statusOf(status);
  const custom = state.statusTints[status] || {};
  return {
    color: custom.color || st.color || '#94a3b8',
    alpha: typeof custom.alpha === 'number' ? custom.alpha : defaultTintAlpha(),
  };
}

function saveStatusTints() {
  try { localStorage.setItem('tb_statusTints1', JSON.stringify(state.statusTints)); } catch (e) { /* 忽略 */ }
}

let tintApplyTimer = 0;
function queueTintApply() {
  clearTimeout(tintApplyTimer);
  tintApplyTimer = setTimeout(() => {
    if (state.view === 'accounts') loadAccounts({ keepSelection: true, preserveScroll: true });
  }, 250);
}

function statusOf(key) {
  return state.statusMap[key] || { key: 'other', label: '其他', color: '#a78bfa' };
}

function isDeregisterStatus(status) {
  return status === 'deleted';
}

function fmtTime(s) {
  if (!s) return '—';
  const t = new Date(s);
  if (Number.isNaN(t.getTime())) return s;
  const pad = (n) => String(n).padStart(2, '0');
  return `${t.getFullYear()}-${pad(t.getMonth() + 1)}-${pad(t.getDate())} ${pad(t.getHours())}:${pad(t.getMinutes())}`;
}

function fmtDate(s) {
  if (!s) return '—';
  const t = new Date(s);
  if (Number.isNaN(t.getTime())) return s;
  const pad = (n) => String(n).padStart(2, '0');
  return `${t.getFullYear()}-${pad(t.getMonth() + 1)}-${pad(t.getDate())}`;
}

// 注销倒计时：根据截止时间算剩余小时
// 已注销：根据「到期时间 - 倒计时小时数」反推当时注销的日期
function deregStartDate(acc) {
  if (!acc.deregisterDeadline || !acc.deregisterHours) return '';
  const end = new Date(acc.deregisterDeadline).getTime();
  if (Number.isNaN(end)) return '';
  const d = new Date(end - acc.deregisterHours * 3600 * 1000);
  const pad = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

function remainInfo(deadline) {
  if (!deadline) return null;
  const end = new Date(deadline).getTime();
  if (Number.isNaN(end)) return null;
  const ms = end - Date.now();
  if (ms <= 0) return { text: '即将转为待注册', cls: 'soon', hours: 0 };
  const hours = ms / 3600000;
  const text = hours >= 48 ? `剩余 ${Math.floor(hours)} 小时` : `剩余 ${hours.toFixed(1)} 小时`;
  return { text, cls: hours < 24 ? 'soon' : '', hours };
}

function toast(message, type = 'info') {
  const root = $('#toast-root');
  const node = document.createElement('div');
  node.className = `toast ${type}`;
  node.textContent = message;
  root.appendChild(node);
  setTimeout(() => {
    node.classList.add('out');
    setTimeout(() => node.remove(), 240);
  }, type === 'err' ? 4200 : 2600);
}

class ApiError extends Error {
  constructor(code, message) {
    super(message);
    this.code = code;
  }
}

/* ---------------- 接口封装 ---------------- */

async function api(path, { method = 'GET', body } = {}) {
  const headers = {};
  if (state.token) headers.Authorization = `Bearer ${state.token}`;
  if (body !== undefined) headers['Content-Type'] = 'application/json';

  let res;
  try {
    res = await fetch(`/api${path}`, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
      credentials: 'same-origin',
    });
  } catch (err) {
    throw new ApiError(9000, '无法连接服务器，请检查网络或服务是否运行');
  }
  if (res.status === 401) {
    handleUnauthorized();
    throw new ApiError(1004, '登录已过期，请重新登录');
  }
  const data = await res.json().catch(() => null);
  if (!data) throw new ApiError(9000, '服务器返回数据异常');
  if (data.code !== 0) throw new ApiError(data.code, data.msg || '请求失败');
  return data.data;
}

async function uploadFile(path, file) {
  const headers = {};
  if (state.token) headers.Authorization = `Bearer ${state.token}`;
  const fd = new FormData();
  fd.append('file', file);
  let res;
  try {
    res = await fetch(`/api${path}`, { method: 'POST', headers, body: fd, credentials: 'same-origin' });
  } catch (err) {
    throw new ApiError(9000, '无法连接服务器');
  }
  if (res.status === 401) {
    handleUnauthorized();
    throw new ApiError(1004, '登录已过期，请重新登录');
  }
  const data = await res.json().catch(() => null);
  if (!data) throw new ApiError(9000, '服务器返回异常');
  if (data.code !== 0) throw new ApiError(data.code, data.msg || '上传失败');
  return data.data;
}

async function downloadFile(path, fallbackName) {
  const headers = {};
  if (state.token) headers.Authorization = `Bearer ${state.token}`;
  const res = await fetch(path, { headers, credentials: 'same-origin' });
  if (!res.ok) {
    const data = await res.json().catch(() => null);
    throw new ApiError(data?.code || 9000, data?.msg || '下载失败');
  }
  const blob = await res.blob();
  const disposition = res.headers.get('Content-Disposition') || '';
  const m = /filename\*=UTF-8''([^;]+)/i.exec(disposition);
  const name = m ? decodeURIComponent(m[1]) : fallbackName;
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = name;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 4000);
  return name;
}

function downloadBlob(blob, fallbackName) {
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = fallbackName;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 4000);
  return fallbackName;
}

function handleUnauthorized() {
  state.token = '';
  state.user = null;
  localStorage.removeItem('tb_token');
  showLogin();
}

function queryString(extra = {}) {
  const p = new URLSearchParams();
  Object.entries({ ...state.filters, ...extra }).forEach(([k, v]) => {
    if (v !== '' && v != null) p.set(k, v);
  });
  return p.toString();
}

/* ---------------- 弹窗 ---------------- */

function showModal({ title, subtitle = '', body = '', footer = '', width = '', onMount, closable = true }) {
  const root = $('#modal-root');
  const mask = document.createElement('div');
  mask.className = 'modal-mask';
  mask.innerHTML = `
    <div class="modal ${width}" role="dialog" aria-modal="true">
      <div class="modal-head">
        <div>
          <h3>${esc(title)}</h3>
          ${subtitle ? `<p>${subtitle}</p>` : ''}
        </div>
        ${closable ? `<button class="icon-btn" data-close title="关闭">${icon('close')}</button>` : ''}
      </div>
      <div class="modal-body">${body}</div>
      ${footer ? `<div class="modal-foot">${footer}</div>` : ''}
    </div>`;
  root.appendChild(mask);

  const entry = { mask, close };
  state.modalStack.push(entry);

  function close() {
    const idx = state.modalStack.indexOf(entry);
    if (idx >= 0) state.modalStack.splice(idx, 1);
    mask.remove();
  }

  if (closable) {
    mask.querySelector('[data-close]')?.addEventListener('click', close);
    mask.addEventListener('mousedown', (e) => {
      if (e.target === mask) close();
    });
  }
  if (onMount) onMount(mask.querySelector('.modal'), close);
  return { el: mask.querySelector('.modal'), close };
}

document.addEventListener('keydown', (e) => {
  if (e.key === 'Escape') {
    hideCtxMenu();
    const top = state.modalStack[state.modalStack.length - 1];
    if (top) top.close();
  }
  if (e.key === '/' && !/input|textarea|select/i.test(document.activeElement.tagName)) {
    const input = $('#f-cardNo');
    if (input && state.view === 'accounts' && !$('#app-view').classList.contains('hidden')) {
      e.preventDefault();
      input.focus();
    }
  }
});

function confirmDialog({ title, text, okText = '确定', danger = false }) {
  return new Promise((resolve) => {
    showModal({
      title,
      body: `<p class="confirm-text">${text}</p>`,
      footer: `<button class="btn btn-ghost" data-cancel>取消</button>
               <button class="btn ${danger ? 'btn-danger' : 'btn-primary'}" data-ok>${esc(okText)}</button>`,
      onMount: (modal, closeFn) => {
        modal.querySelector('[data-cancel]').addEventListener('click', () => { closeFn(); resolve(false); });
        modal.querySelector('[data-ok]').addEventListener('click', () => { closeFn(); resolve(true); });
        setTimeout(() => modal.querySelector('[data-ok]').focus(), 30);
      },
    });
  });
}

/* ---------------- 登录 / 会话 ---------------- */

function showLogin() {
  $('#app-view').classList.add('hidden');
  $('#login-view').classList.remove('hidden');
  $('#login-password').value = '';
  $('#login-username').value = localStorage.getItem('tb_username') || 'admin';
  $('#login-server').textContent = location.host;
  setTimeout(() => $('#login-password').focus(), 60);
}

function showApp() {
  $('#login-view').classList.add('hidden');
  $('#app-view').classList.remove('hidden');
  const u = state.user || {};
  $('#user-name').textContent = u.name || u.username || '用户';
  $('#user-role').textContent = `@${u.username || ''} · ${u.role === 'admin' ? '管理员' : '操作员'}`;
  $('#user-avatar').textContent = (u.name || u.username || 'U').slice(0, 1).toUpperCase();
  $('#server-chip span').textContent = location.host;
}

async function doLogin(username, password) {
  const data = await api('/auth/login', { method: 'POST', body: { username, password, device: 'web' } });
  state.token = data.token;
  state.user = data.user;
  localStorage.setItem('tb_token', data.token);
  localStorage.setItem('tb_username', username);
  return data;
}

$('#login-form').addEventListener('submit', async (e) => {
  e.preventDefault();
  const btn = $('#login-submit');
  const errBox = $('.login-error');
  if (errBox) errBox.remove();
  btn.disabled = true;
  btn.textContent = '登录中…';
  try {
    const username = $('#login-username').value.trim();
    const password = $('#login-password').value;
    await doLogin(username, password);
    if (!$('#login-remember').checked) localStorage.removeItem('tb_username');
    showApp();
    await bootstrap();
    toast('登录成功', 'ok');
  } catch (err) {
    const box = document.createElement('p');
    box.className = 'login-error';
    box.textContent = err.message;
    $('#login-form').insertBefore(box, $('#login-submit'));
  } finally {
    btn.disabled = false;
    btn.textContent = '登 录';
  }
});

$('#btn-logout').addEventListener('click', async () => {
  const yes = await confirmDialog({ title: '退出登录', text: '确定要退出当前账号吗？', okText: '退出' });
  if (!yes) return;
  try { await api('/auth/logout', { method: 'POST' }); } catch (_) { /* 忽略 */ }
  state.token = '';
  state.user = null;
  state.selected.clear();
  localStorage.removeItem('tb_token');
  showLogin();
});

/* ---------------- 启动与元数据 ---------------- */

async function bootstrap() {
  try {
    const meta = await api('/meta');
    state.meta = meta;
    state.statusMap = Object.fromEntries((meta.statuses || []).map((s) => [s.key, s]));
    $('#login-brand-title').textContent = meta.title || '团播账号管理系统';
    document.title = meta.title || '团播账号管理系统';
    renderFilters();
    renderQRCodes();
    renderLegend();
    loadTodos();
    applyTint();
    renderLogChips();
    switchView('accounts');
  } catch (err) {
    toast(err.message, 'err');
  }
}

function todoDateAfter(days) {
  const d = new Date();
  d.setDate(d.getDate() + days);
  const p = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`;
}

function applyTodoCollapse() {
  const bar = $('#todo-bar');
  if (!bar) return;
  const collapsed = localStorage.getItem('tb_todoCollapsed') === '1';
  bar.classList.toggle('collapsed', collapsed);
  $('#btn-todo-toggle')?.setAttribute('aria-expanded', collapsed ? 'false' : 'true');
}

function renderTodos() {
  const list = $('#todo-list');
  const count = $('#todo-count');
  if (!list || !count) return;
  const todos = state.todos || [];
  const pending = todos.filter((t) => t.status !== 'done').length;
  count.textContent = pending > 0 ? `${pending} 项待办` : '没有';
  count.classList.toggle('none', pending === 0);
  if (!todos.length) {
    list.innerHTML = '<div class="todo-empty">暂无待办，点击右上角「账号交接」发起</div>';
    return;
  }
  list.innerHTML = todos.map((t) => {
    const done = t.status === 'done';
    return `
      <div class="todo-item ${done ? 'done' : ''}" data-todo-id="${esc(t.id)}" title="点击管理这条待办">
        <div class="todo-item-top">
          <b>${esc(t.team)}</b>
          <span class="todo-status ${done ? 'done' : 'pending'}">${done ? '已完成' : '待完成'}</span>
        </div>
        <div class="todo-item-meta">需要 <b>${t.count}</b> 个号 · ${esc(t.needDate)}</div>
        ${t.note ? `<div class="todo-item-note" title="${esc(t.note)}">${esc(t.note)}</div>` : ''}
      </div>`;
  }).join('');
}

async function loadTodos() {
  try {
    const res = await api('/todos');
    state.todos = res.todos || [];
    renderTodos();
  } catch (err) {
    if (err.code !== 1004) console.warn('加载待办失败', err);
  }
}

function openTodoCreate() {
  const teams = state.meta.teams || [];
  const options = teams.length
    ? teams.map((t) => `<option value="${esc(t)}">${esc(t)}</option>`).join('')
    : '<option value="">暂无团队，请先在设置里添加团队</option>';
  showModal({
    title: '账号交接',
    subtitle: '登记某个团队需要在什么日期前拿到几个号，会出现在顶部待办栏',
    width: '',
    body: `
      <div class="form-grid">
        <label class="field"><span>选择团队</span><select id="todo-team" ${teams.length ? '' : 'disabled'}>${options}</select></label>
        <label class="field"><span>需要几个号</span><input id="todo-count-input" type="number" min="1" max="999" step="1" value="1"></label>
        <label class="field"><span>需要日期</span><input id="todo-date" type="date" value="${todoDateAfter(1)}"></label>
        <label class="field wide"><span>备注（可选）</span><input id="todo-note" maxlength="200" placeholder="例如：优先老号 / 需要已实名"></label>
      </div>`,
    footer: `
      <span class="left">保存后所有登录用户都能在顶部待办栏看到</span>
      <button class="btn btn-ghost" data-cancel>取消</button>
      <button class="btn btn-primary" data-save ${teams.length ? '' : 'disabled'}>${icon('check')}加入待办</button>`,
    onMount: (modal, closeFn) => {
      modal.querySelector('[data-cancel]').addEventListener('click', closeFn);
      const btn = modal.querySelector('[data-save]');
      btn.addEventListener('click', async () => {
        const team = modal.querySelector('#todo-team').value.trim();
        const count = Number(modal.querySelector('#todo-count-input').value);
        const needDate = modal.querySelector('#todo-date').value;
        const note = modal.querySelector('#todo-note').value.trim();
        if (!team) { toast('请选择团队', 'err'); return; }
        if (!Number.isInteger(count) || count < 1 || count > 999) { toast('需要号的个数为 1-999', 'err'); return; }
        if (!needDate) { toast('请选择需要日期', 'err'); return; }
        btn.disabled = true;
        try {
          await api('/todos', { method: 'POST', body: { team, count, needDate, note } });
          toast('已加入待办', 'ok');
          closeFn();
          localStorage.setItem('tb_todoCollapsed', '0');
          applyTodoCollapse();
          await loadTodos();
        } catch (err) {
          toast(err.message, 'err');
        } finally {
          btn.disabled = false;
        }
      });
    },
  });
}

function openTodoSettings(focusId = '') {
  const todos = state.todos || [];
  const rows = todos.map((t) => {
    const done = t.status === 'done';
    return `
      <div class="todo-settings-row ${done ? 'done' : ''}" data-id="${esc(t.id)}">
        <label>
          <input type="checkbox" data-todo-check ${done ? 'checked' : ''}>
          <span class="todo-settings-main">
            <b>${esc(t.team)} · ${t.count} 个号</b>
            <span>需要日期 ${esc(t.needDate)}${t.note ? ' · ' + esc(t.note) : ''}${done && t.completedBy ? ' · ' + esc(t.completedBy) + ' 已完成' : ''}</span>
          </span>
        </label>
        <button class="icon-btn" data-todo-del title="删除待办">${icon('trash')}</button>
      </div>`;
  }).join('');
  showModal({
    title: '待办栏设置',
    subtitle: '勾选表示已完成；已完成会变灰并排到后面，也可以删除',
    width: '',
    body: todos.length
      ? `<div class="todo-settings-list">${rows}</div>`
      : '<div class="todo-empty">当前没有待办。点击下方「新增交接」发起一条。</div>',
    footer: `
      <button class="btn btn-ghost" data-add>${icon('plus')}新增交接</button>
      <span class="left">完成后勾选即可</span>
      <button class="btn btn-primary" data-close>关闭</button>`,
    onMount: (modal, closeFn) => {
      modal.querySelectorAll('[data-close]').forEach((el) => el.addEventListener('click', closeFn));
      modal.querySelector('[data-add]').addEventListener('click', () => { closeFn(); openTodoCreate(); });
      modal.querySelectorAll('.todo-settings-row').forEach((row) => {
        const id = row.dataset.id;
        const cb = row.querySelector('[data-todo-check]');
        cb.addEventListener('change', async () => {
          cb.disabled = true;
          const want = cb.checked ? 'done' : 'pending';
          try {
            await api(`/todos/${encodeURIComponent(id)}`, { method: 'PUT', body: { status: want } });
            await loadTodos();
            row.classList.toggle('done', want === 'done');
            const current = (state.todos || []).find((x) => x.id === id);
            if (current) {
              const b = row.querySelector('.todo-settings-main span');
              const done = current.status === 'done';
              if (b) b.textContent = `需要日期 ${current.needDate}${current.note ? ' · ' + current.note : ''}${done && current.completedBy ? ' · ' + current.completedBy + ' 已完成' : ''}`;
            }
            toast(want === 'done' ? '已标记完成' : '已恢复待办', 'ok');
          } catch (err) {
            cb.checked = !cb.checked;
            toast(err.message, 'err');
          } finally {
            cb.disabled = false;
          }
        });
        row.querySelector('[data-todo-del]').addEventListener('click', async () => {
          const ok = await confirmDialog({ title: '删除待办', text: '确定删除这条账号交接待办吗？', okText: '删除', danger: true });
          if (!ok) return;
          try {
            await api(`/todos/${encodeURIComponent(id)}`, { method: 'DELETE' });
            row.remove();
            await loadTodos();
            toast('已删除', 'ok');
          } catch (err) {
            toast(err.message, 'err');
          }
        });
      });
      if (focusId) {
        const target = modal.querySelector(`.todo-settings-row[data-id="${CSS.escape(focusId)}"]`);
        if (target) {
          target.scrollIntoView({ block: 'nearest' });
          target.style.borderColor = 'var(--accent)';
        }
      }
    },
  });
}

function renderQRCodes() {
  const base = ((state.meta && state.meta.lanUrl) || location.origin).replace(/\/+$/, '');
  const webUrl = base + '/';
  const apkUrl = base + '/download/android';
  const qw = $('#qr-web');
  const qa = $('#qr-android');
  if (qw) qw.src = `/api/qr?text=${encodeURIComponent(webUrl)}`;
  if (qa) qa.src = `/api/qr?text=${encodeURIComponent(apkUrl)}`;
  const cw = $('#qr-web-card');
  const ca = $('#qr-android-card');
  if (cw) cw.href = webUrl;
  if (ca) ca.href = apkUrl;
}

function renderFilters() {
  const teams = state.meta.teams || [];
  const sc = $('#status-chips');
  if (sc) {
    const opts = [{ key: '', label: '全部' }].concat(state.meta.statuses || []);
    sc.innerHTML = opts.map((s) => `
      <button type="button" class="chip-btn ${state.filters.status === s.key ? 'active' : ''}" data-status="${esc(s.key)}">${esc(s.label)}</button>`).join('');
  }
  const tc = $('#team-chips');
  if (tc) {
    const opts = [{ value: '', label: '全部团队' }, { value: '__none__', label: '未分配' }]
      .concat(teams.map((t) => ({ value: t, label: t })));
    tc.innerHTML = opts.map((o) => `
      <button type="button" class="chip-btn ${state.filters.team === o.value ? 'active' : ''}" data-team="${esc(o.value)}">${esc(o.label)}</button>`).join('');
  }
}

function renderLegend() {
  $('#legend-status').innerHTML = (state.meta.statuses || [])
    .map((s) => `<span class="legend-item" style="--c:${esc(s.color)}"><i></i>${esc(s.label)}</span>`)
    .join('');
}

async function refreshMeta() {
  try {
    const meta = await api('/meta');
    state.meta = meta;
    state.statusMap = Object.fromEntries((meta.statuses || []).map((s) => [s.key, s]));
    renderFilters();
    renderQRCodes();
    renderLegend();
    loadTodos();
    renderLogChips();
  } catch (_) { /* 忽略 */ }
}

/* ---------------- 页签切换 ---------------- */

function switchView(view) {
  state.view = view;
  $$('.vsw').forEach((b) => b.classList.toggle('active', b.dataset.view === view));
  $('#view-accounts').classList.toggle('hidden', view !== 'accounts');
  $('#view-records').classList.toggle('hidden', view !== 'records');
  if (view === 'accounts') loadAccounts({ keepSelection: true, preserveScroll: true });
  else loadRecordTab();
}

function switchRecordTab(tab) {
  state.recordTab = tab;
  $$('#record-tabs .sub-tab').forEach((b) => b.classList.toggle('active', b.dataset.tab === tab));
  ['all', 'dereg', 'reg'].forEach((t) => $(`#pane-${t}`).classList.toggle('hidden', t !== tab));
  loadRecordTab();
}

function loadRecordTab() {
  if (state.recordTab === 'all') loadLogs();
  else if (state.recordTab === 'dereg') loadRecords('dereg');
  else loadRecords('reg');
}

document.addEventListener('click', (e) => {
  const btn = e.target.closest('[data-view]');
  if (btn) switchView(btn.dataset.view);
});

$('#record-tabs').addEventListener('click', (e) => {
  const btn = e.target.closest('[data-tab]');
  if (btn) switchRecordTab(btn.dataset.tab);
});

/* ---------------- 账号列表 ---------------- */

async function loadAccounts({ keepSelection = false, preserveScroll = false } = {}) {
  const snap = preserveScroll ? captureListScroll() : null;
  state.loading = true;
  if (!keepSelection) state.selected.clear();
  // 后台刷新不铺骨架屏，避免表格高度突变把滚动位置顶回顶部
  if (!preserveScroll) {
    renderSkeleton();
    const wrap = document.querySelector('#view-accounts .table-wrap');
    if (wrap) {
      wrap.scrollTop = 0;
      wrap.scrollLeft = 0;
    }
  }
  try {
    const qs = queryString({ page: state.page, pageSize: state.pageSize });
    const data = await api(`/accounts?${qs}`);
    state.list = data.list || [];
    state.total = data.total || 0;
    const maxPage = Math.max(1, Math.ceil(state.total / state.pageSize));
    if (state.page > maxPage && state.total > 0) {
      state.page = maxPage;
      state.loading = false;
      return loadAccounts();
    }
    renderTable();
    renderPager();
    restoreListScroll(snap);
  } catch (err) {
    if (err.code !== 1004) toast(err.message, 'err');
    state.list = [];
    state.total = 0;
    renderTable();
    renderPager();
    restoreListScroll(snap);
  } finally {
    state.loading = false;
  }
}

// 记住/恢复列表滚动位置（表格是内部滚动容器，重绘会回到顶部）
function captureListScroll() {
  const wrap = document.querySelector('#view-accounts .table-wrap');
  return {
    top: wrap ? wrap.scrollTop : 0,
    left: wrap ? wrap.scrollLeft : 0,
    y: window.scrollY || 0,
  };
}

function restoreListScroll(snap) {
  if (!snap) return;
  const wrap = document.querySelector('#view-accounts .table-wrap');
  if (wrap) {
    wrap.scrollTop = snap.top;
    wrap.scrollLeft = snap.left;
  }
  if (snap.y && Math.abs((window.scrollY || 0) - snap.y) > 2) window.scrollTo(0, snap.y);
}

function renderSkeleton() {
  const tbody = $('#account-tbody');
  $('#empty-state').classList.add('hidden');
  $('#account-table').classList.remove('hidden');
  tbody.innerHTML = Array.from({ length: 6 }).map(() => `
    <tr class="skeleton-row">
      ${Array.from({ length: 17 }).map((_, i) => `<td>${i === 0 ? '' : `<div class="sk" style="width:${40 + (i * 13) % 70}%"></div>`}</td>`).join('')}
    </tr>`).join('');
}

function renderTable() {
  const tbody = $('#account-tbody');
  const table = $('#account-table');
  const empty = $('#empty-state');
  $('#list-meta').innerHTML = `共 <b>${state.total}</b> 条 · 本表独立排序：账号状态 → 未分团(按号卡实名人) → 团队 → 号卡实名人`;
  $('#pager-total').textContent = `共 ${state.total} 条`;

  if (!state.list.length) {
    tbody.innerHTML = '';
    table.classList.add('hidden');
    empty.classList.remove('hidden');
    $('#check-all').checked = false;
    renderBulkbar();
    return;
  }
  table.classList.remove('hidden');
  empty.classList.add('hidden');

  const startIdx = (state.page - 1) * state.pageSize;
  tbody.innerHTML = state.list.map((a, i) => {
    const st = statusOf(a.status);
    const tint = statusTint(a.status);
    const rgb = hexToRgb(tint.color);
    const checked = state.selected.has(a.id) ? 'checked' : '';
    const remain = a.status === 'deleted' ? remainInfo(a.deregisterDeadline) : null;
    const deregDate = a.status === 'deleted' ? deregStartDate(a) : '';
    const cd = remain
      ? `<span class="cd ${remain.cls}">${esc(remain.text)}</span>${deregDate ? `<span class="cd-date">注销于 ${esc(deregDate)}</span>` : ''}`
      : '';
    return `
      <tr data-id="${esc(a.id)}" style="--st-rgb:${rgb};--st-alpha:${tint.alpha}" class="${state.selected.has(a.id) ? 'selected' : ''}">
        <td class="c-check"><input type="checkbox" data-select="${esc(a.id)}" ${checked}></td>
        <td class="c-idx">${startIdx + i + 1}</td>
        <td class="c-card mono">${esc(a.cardNo) || '<span class="dim">—</span>'}</td>
        <td class="c-card">${esc(ownerText(a.ownerName)) || '<span class="dim">—</span>'}</td>
        <td class="c-card hide-sm">${esc(a.source) || '<span class="dim">—</span>'}</td>
        <td class="c-card hide-sm">${esc(a.location) || '<span class="dim">—</span>'}</td>
        <td class="c-dy c-realname">
          <div class="realname-cell">
            <span>${esc(a.realName) || '<span class="dim">—</span>'}</span>
            ${a.realNameNeedChange ? '<span class="rn-flag">○ 需更换实名</span>' : ''}
          </div>
        </td>
        <td class="c-dy">${esc(a.douyinName) || '<span class="dim">—</span>'}</td>
        <td class="c-dy mono">${esc(a.uid) || '<span class="dim">—</span>'}</td>
        <td class="c-dy mono">${esc(a.douyinId) || '<span class="dim">—</span>'}</td>
        <td class="c-dy hide-sm">${esc(a.guild) || '<span class="dim">—</span>'}</td>
        <td class="c-status">
          <div class="status-cell">
            <span class="pill" style="--c:${esc(st.color)};--c-rgb:${rgb};--c-ink:${themeInk(st.color)}"><i></i>${esc(st.label)}</span>
            ${cd}
          </div>
        </td>
        <td>${a.team ? `<span class="team-tag" style="color:${tagColor(a.team)}">${esc(a.team)}</span>` : '<span class="team-tag none">未分团</span>'}</td>
        <td>${a.host ? `<span style="color:${tagColor(a.team || a.host)}">${esc(a.host)}</span>` : '<span class="dim">—</span>'}</td>
        <td class="hide-md nowrap-ellipsis" title="${esc(a.remark)}">${esc(a.remark) || '<span class="dim">—</span>'}</td>
        <td class="c-ops">
          <div class="row-actions">
            <button class="row-btn" data-edit="${esc(a.id)}" title="编辑账号">${icon('edit')}编辑</button>
            <button class="row-btn danger" data-delete="${esc(a.id)}" title="删除账号">${icon('trash')}删除</button>
          </div>
        </td>
        <td class="hide-sm dim">${fmtDate(a.createdAt)}</td>
      </tr>`;
  }).join('');

  requestAnimationFrame(updateHScroll);
  const allChecked = state.list.every((a) => state.selected.has(a.id));
  $('#check-all').checked = allChecked && state.list.length > 0;
  renderBulkbar();
}

/* ---------------- 移动端悬浮水平滚动条 ---------------- */

let hsLastActive = Date.now();
let hsDragActive = false;
let hsHideTimer = 0;

function markHScrollActive() {
  hsLastActive = Date.now();
  clearTimeout(hsHideTimer);
  hsHideTimer = setTimeout(updateHScroll, 3100);
  updateHScroll();
}

function updateHScroll() {
  const el = $('#hscroll');
  if (!el) return;
  const wrap = $('#table-wrap');
  const rows = document.querySelectorAll('#account-tbody tr[data-id]');
  const mobile = window.matchMedia('(max-width: 860px)').matches;
  // 3 秒没有拖动/滚动就自动收起
  const active = hsDragActive || Date.now() - hsLastActive < 3000;
  let show = false;
  if (mobile && active && wrap && rows.length) {
    const overflow = wrap.scrollWidth - wrap.clientWidth;
    if (overflow > 4) {
      show = [...rows].some((r) => {
        const b = r.getBoundingClientRect();
        return b.bottom > 64 && b.top < window.innerHeight - 20;
      });
    }
  }
  el.classList.toggle('hidden', !show);
  document.body.classList.toggle('has-hscroll', show);
  if (!show) return;
  const track = $('#hscroll-track');
  const thumb = $('#hscroll-thumb');
  const trackW = track.clientWidth;
  const overflow = wrap.scrollWidth - wrap.clientWidth;
  const thumbW = Math.max(36, Math.round(trackW * wrap.clientWidth / Math.max(1, wrap.scrollWidth)));
  thumb.style.width = `${thumbW}px`;
  const maxLeft = Math.max(1, trackW - thumbW);
  const ratio = overflow > 0 ? wrap.scrollLeft / overflow : 0;
  thumb.style.transform = `translateX(${Math.round(ratio * maxLeft)}px)`;
}

(function bindHScroll() {
  const el = $('#hscroll');
  if (!el) return;
  const wrap = $('#table-wrap');
  const track = $('#hscroll-track');
  const thumb = $('#hscroll-thumb');
  let drag = null;

  thumb.addEventListener('pointerdown', (e) => {
    if (!wrap) return;
    drag = { x: e.clientX, left: wrap.scrollLeft };
    hsDragActive = true;
    markHScrollActive();
    thumb.setPointerCapture(e.pointerId);
    e.preventDefault();
  });
  thumb.addEventListener('pointermove', (e) => {
    if (!drag || !wrap) return;
    const trackW = track.clientWidth;
    const thumbW = thumb.offsetWidth;
    const maxLeft = Math.max(1, trackW - thumbW);
    const overflow = wrap.scrollWidth - wrap.clientWidth;
    wrap.scrollLeft = drag.left + ((e.clientX - drag.x) / maxLeft) * overflow;
    markHScrollActive();
  });
  const endDrag = () => { drag = null; hsDragActive = false; markHScrollActive(); };
  thumb.addEventListener('pointerup', endDrag);
  thumb.addEventListener('pointercancel', endDrag);

  track.addEventListener('pointerdown', (e) => {
    if (!wrap || e.target === thumb) return;
    const rect = track.getBoundingClientRect();
    const ratio = Math.min(1, Math.max(0, (e.clientX - rect.left) / Math.max(1, rect.width)));
    wrap.scrollLeft = ratio * (wrap.scrollWidth - wrap.clientWidth);
    markHScrollActive();
  });

  if (wrap) wrap.addEventListener('scroll', markHScrollActive, { passive: true });
  window.addEventListener('scroll', markHScrollActive, { passive: true });
  window.addEventListener('touchstart', markHScrollActive, { passive: true });
  window.addEventListener('resize', updateHScroll);
  setTimeout(updateHScroll, 300);
})();

function renderBulkbar() {
  const bar = $('#bulkbar');
  bar.classList.toggle('hidden', state.selected.size === 0);
  $('#bulk-num').textContent = state.selected.size;
}

function renderPager() {
  const maxPage = Math.max(1, Math.ceil(state.total / state.pageSize));
  $('#page-prev').disabled = state.page <= 1;
  $('#page-next').disabled = state.page >= maxPage;
  $('#page-jump').value = state.page;
  $('#page-jump').max = maxPage;
  $('#page-size').value = String(state.pageSize);

  const nums = [];
  const push = (n) => nums.push(n);
  if (maxPage <= 7) {
    for (let i = 1; i <= maxPage; i++) push(i);
  } else {
    push(1);
    let start = Math.max(2, state.page - 2);
    let end = Math.min(maxPage - 1, state.page + 2);
    if (state.page <= 3) { start = 2; end = 5; }
    if (state.page >= maxPage - 2) { start = maxPage - 4; end = maxPage - 1; }
    if (start > 2) push('...');
    for (let i = start; i <= end; i++) push(i);
    if (end < maxPage - 1) push('...');
    push(maxPage);
  }
  $('#page-numbers').innerHTML = nums.map((n) => n === '...'
    ? `<span class="page-num" style="border:none;background:none;cursor:default">…</span>`
    : `<button class="page-num ${n === state.page ? 'active' : ''}" data-page="${n}">${n}</button>`
  ).join('');
}

/* ---------------- 表格交互 ---------------- */

$('#account-tbody').addEventListener('click', (e) => {
  const edit = e.target.closest('[data-edit]');
  const del = e.target.closest('[data-delete]');
  if (edit) return openAccountForm(edit.dataset.edit);
  if (del) return removeAccount(del.dataset.delete);
  // 左键单击整行不再打开编辑，避免误触；编辑请点「操作」列的按钮或右键菜单
});

$('#account-tbody').addEventListener('change', (e) => {
  const box = e.target.closest('[data-select]');
  if (!box) return;
  const id = box.dataset.select;
  if (box.checked) state.selected.add(id); else state.selected.delete(id);
  box.closest('tr').classList.toggle('selected', box.checked);
  requestAnimationFrame(updateHScroll);
  const allChecked = state.list.every((a) => state.selected.has(a.id));
  $('#check-all').checked = allChecked && state.list.length > 0;
  renderBulkbar();
});

$('#check-all').addEventListener('change', (e) => {
  state.list.forEach((a) => {
    if (e.target.checked) state.selected.add(a.id); else state.selected.delete(a.id);
  });
  renderTable();
});

/* ---------------- 右键菜单 ---------------- */

function hideCtxMenu() {
  const menu = $('#ctx-menu');
  if (menu) {
    menu.classList.add('hidden');
    menu.innerHTML = '';
    menu.style.left = '';
    menu.style.top = '';
  }
}

document.addEventListener('mousedown', (e) => {
  const menu = $('#ctx-menu');
  if (menu && !menu.classList.contains('hidden') && !menu.contains(e.target)) hideCtxMenu();
});
window.addEventListener('scroll', hideCtxMenu, true);
window.addEventListener('resize', hideCtxMenu);

// 右键「更改状态」子菜单的展示顺序（只影响该菜单）
const CTX_STATUS_ORDER = ['wait_reg', 'wait_real', 'new', 'using', 'wait_del', 'deleted', 'banned', 'other'];

function ctxStatuses() {
  const rank = (key) => {
    const i = CTX_STATUS_ORDER.indexOf(key);
    return i < 0 ? 99 : i;
  };
  return [...(state.meta.statuses || [])].sort((a, b) => rank(a.key) - rank(b.key));
}

function showContextMenu(acc, x, y) {
  const menu = $('#ctx-menu');
  const statuses = ctxStatuses();
  menu.innerHTML = `
    <div class="ctx-title">${esc(acc.cardNo || acc.douyinName || acc.id)}${acc.ownerName ? ' · ' + esc(ownerText(acc.ownerName)) : ''}</div>
    <button class="ctx-item" data-act="detail">${icon('info')}查看全部信息</button>
    <button class="ctx-item" data-act="edit">${icon('edit')}编辑账号</button>
    <div class="ctx-sub">
      <button class="ctx-item" data-act="status-menu">${icon('shield')}更改状态</button>
      <div class="ctx-submenu">
        ${statuses.map((s) => `<button class="ctx-item" data-act="status" data-status="${esc(s.key)}">
          <span style="width:8px;height:8px;border-radius:50%;background:${esc(s.color)};display:inline-block"></span>
          ${esc(s.label)}${acc.status === s.key ? ' <span style="margin-left:auto;color:var(--accent)">✓</span>' : ''}
        </button>`).join('')}
      </div>
    </div>
    <button class="ctx-item" data-act="handover">${icon('transfer')}账号交接…</button>
    <button class="ctx-item" data-act="copy">${icon('card')}复制手机卡号</button>
    <div class="ctx-sep"></div>
    <button class="ctx-item danger" data-act="delete">${icon('trash')}删除账号</button>`;

  menu.classList.remove('hidden');
  menu.style.left = `${Math.min(x, window.innerWidth - 220)}px`;
  menu.style.top = `${Math.min(y, window.innerHeight - 280)}px`;

  menu.onclick = async (e) => {
    const btn = e.target.closest('[data-act]');
    if (!btn) return;
    const act = btn.dataset.act;
    if (act === 'status-menu') {
      e.stopPropagation();
      return;
    }
    hideCtxMenu();
    if (act === 'edit') return openAccountForm(acc.id);
    if (act === 'handover') return openHandover([acc.id]);
    if (act === 'copy') {
      try {
        await navigator.clipboard.writeText(acc.cardNo || acc.douyinName || '');
        toast('已复制：' + (acc.cardNo || acc.douyinName || ''), 'ok');
      } catch (_) {
        toast('复制失败，请手动选择文本', 'warn');
      }
      return;
    }
    if (act === 'delete') return removeAccount(acc.id);
    if (act === 'detail') return showAccountDetail(acc);
    if (act === 'status') return changeStatus(acc, btn.dataset.status);
  };
}

// 抖音实名列：连续右键 3 次（900ms 内）才打开实名菜单；其他位置右键 = 行菜单
let rnRightCount = 0;
let rnRightAt = 0;
let rnRightId = '';

$('#account-tbody').addEventListener('contextmenu', (e) => {
  const row = e.target.closest('tr[data-id]');
  if (!row) return;
  const acc = state.list.find((a) => a.id === row.dataset.id);
  if (!acc) return;
  e.preventDefault();
  // 移动端长按会触发浏览器 contextmenu，这里直接吞掉；手机统一用双击打开菜单
  if (window.matchMedia('(pointer: coarse)').matches && window.innerWidth <= 860) return;
  if (e.target.closest('td.c-realname')) {
    const now = Date.now();
    if (rnRightId !== acc.id || now - rnRightAt > 900) rnRightCount = 0;
    rnRightCount += 1;
    rnRightAt = now;
    rnRightId = acc.id;
    if (rnRightCount >= 3) {
      rnRightCount = 0;
      showRealNameMenu(acc, e.clientX, e.clientY);
    }
    return;
  }
  showContextMenu(acc, e.clientX, e.clientY);
});

function todayStr() {
  const d = new Date();
  const pad = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

function appendRemark(oldRemark, text) {
  const base = (oldRemark || '').trim();
  return base ? `${base} ${text}` : text;
}

// 抖音实名专用菜单（右键实名单元格 / 左键三击）
function showRealNameMenu(acc, x, y) {
  const menu = $('#ctx-menu');
  menu.innerHTML = `
    <div class="ctx-title">抖音实名：${esc(acc.realName || '未填写')}${acc.realNameNeedChange ? '（需更换）' : ''}</div>
    <button class="ctx-item" data-rn="mark">${icon('shield')}需更换实名</button>
    <button class="ctx-item" data-rn="update">${icon('edit')}更新实名…</button>`;
  menu.classList.remove('hidden');
  menu.style.left = `${Math.min(x, window.innerWidth - 230)}px`;
  menu.style.top = `${Math.min(y, window.innerHeight - 140)}px`;
  menu.onclick = async (e) => {
    const btn = e.target.closest('[data-rn]');
    if (!btn) return;
    hideCtxMenu();
    if (btn.dataset.rn === 'mark') await markRealName(acc);
    else openRealNameUpdate(acc);
  };
}

async function markRealName(acc) {
  if (acc.realNameNeedChange) {
    toast('该账号已经是「需更换实名」状态', 'warn');
    return;
  }
  const oldName = acc.realName || '空';
  const remark = appendRemark(acc.remark, `原实名${oldName} 日期${todayStr()} 需更换实名`);
  try {
    await api(`/accounts/${encodeURIComponent(acc.id)}`, {
      method: 'PUT',
      body: { ...accountPayload(acc), realNameNeedChange: true, remark },
    });
    toast('已标记：需更换实名', 'ok');
    await reloadCurrent();
  } catch (err) {
    toast(err.message, 'err');
  }
}

function openRealNameUpdate(acc) {
  showModal({
    title: '更新抖音实名',
    subtitle: `当前实名：${esc(acc.realName || '未填写')}${acc.realNameNeedChange ? ' · 已标记需更换' : ''}`,
    body: `
      <label class="field"><span>新的抖音实名</span><input id="rn-new" value="${esc(acc.realName)}" placeholder="填写新的实名"></label>
      <p class="muted">保存后会去掉「需更换实名」标记，并在备注追加【现实名xxx  日期xxx】。</p>`,
    footer: `<button class="btn btn-ghost" data-cancel>取消</button>
             <button class="btn btn-primary" data-save>${icon('check')}保存</button>`,
    onMount: (modal, closeFn) => {
      const input = modal.querySelector('#rn-new');
      const save = async () => {
        const newName = input.value.trim();
        if (!newName) {
          toast('请填写新的抖音实名', 'warn');
          input.focus();
          return;
        }
        const remark = appendRemark(acc.remark, `【现实名${newName}  日期${todayStr()}】`);
        const btn = modal.querySelector('[data-save]');
        btn.disabled = true;
        try {
          await api(`/accounts/${encodeURIComponent(acc.id)}`, {
            method: 'PUT',
            body: { ...accountPayload(acc), realName: newName, realNameNeedChange: false, remark },
          });
          toast('实名已更新', 'ok');
          closeFn();
          await reloadCurrent();
        } catch (err) {
          toast(err.message, 'err');
          btn.disabled = false;
        }
      };
      modal.querySelector('[data-cancel]').addEventListener('click', closeFn);
      modal.querySelector('[data-save]').addEventListener('click', save);
      input.addEventListener('keydown', (e) => { if (e.key === 'Enter') save(); });
      setTimeout(() => input.focus(), 50);
    },
  });
}

// 查看账号全部信息（右键菜单 / 手机双击菜单进入）
function showAccountDetail(acc) {
  const st = statusOf(acc.status);
  const remain = acc.status === 'deleted' ? remainInfo(acc.deregisterDeadline) : null;
  const deregDate = acc.status === 'deleted' ? deregStartDate(acc) : '';
  const items = [
    ['手机卡号', acc.cardNo],
    ['号卡实名人', ownerText(acc.ownerName)],
    ['来源', acc.source],
    ['位置', acc.location],
    ['抖音实名', (acc.realName || '') + (acc.realNameNeedChange ? '（需更换实名）' : '')],
    ['抖音名', acc.douyinName],
    ['UID', acc.uid],
    ['抖音号', acc.douyinId],
    ['公会', acc.guild],
    ['账号状态', st.label + (remain ? `（${remain.text}）` : '') + (deregDate ? `，注销于 ${deregDate}` : '')],
    ['所属团队', acc.team || '未分团'],
    ['账号主持', acc.host],
    ['备注', acc.remark],
    ['创建时间', fmtTime(acc.createdAt)],
    ['更新时间', fmtTime(acc.updatedAt)],
  ];
  showModal({
    title: '账号详情',
    subtitle: acc.cardNo || acc.douyinName || acc.id,
    body: `<div class="acct-detail">${items.map(([k, v]) => `<div class="k">${esc(k)}</div><div class="v">${esc(v) || '<span class="dim">—</span>'}</div>`).join('')}</div>`,
    footer: `<button class="btn btn-ghost" data-cancel>关闭</button>
             <button class="btn btn-primary" data-detail-edit>${icon('edit')}编辑账号</button>`,
    onMount: (modal, closeFn) => {
      modal.querySelector('[data-cancel]').addEventListener('click', closeFn);
      modal.querySelector('[data-detail-edit]').addEventListener('click', () => {
        closeFn();
        openAccountForm(acc.id);
      });
    },
  });
}

let lastTapAt = 0;
let lastTapId = '';
$('#account-tbody').addEventListener('touchend', (e) => {
  if (!(window.matchMedia('(pointer: coarse)').matches || window.innerWidth <= 860)) return;
  if (e.target.closest('button, input, label, a')) return;
  const row = e.target.closest('tr[data-id]');
  if (!row) return;
  const now = Date.now();
  if (now - lastTapAt < 320 && lastTapId === row.dataset.id) {
    lastTapAt = 0;
    lastTapId = '';
    const acc = state.list.find((a) => a.id === row.dataset.id);
    if (!acc) return;
    const t = e.changedTouches && e.changedTouches[0];
    const x = t ? t.clientX : window.innerWidth - 230;
    const y = t ? t.clientY : window.innerHeight / 2;
    showContextMenu(acc, x, y);
  } else {
    lastTapAt = now;
    lastTapId = row.dataset.id;
  }
}, { passive: true });
function accountPayload(acc) {
  return {
    cardNo: acc.cardNo, ownerName: acc.ownerName, source: acc.source, location: acc.location,
    realName: acc.realName, douyinName: acc.douyinName, uid: acc.uid, douyinId: acc.douyinId,
    guild: acc.guild, status: acc.status, team: acc.team, host: acc.host, remark: acc.remark,
    realNameNeedChange: !!acc.realNameNeedChange,
    deregisterHours: acc.deregisterHours || 0,
  };
}

async function changeStatus(acc, status) {
  if (!status || acc.status === status) return;
  // 新号 ↔ 正在使用：如果已有完整抖音信息，直接切，不弹窗
  const direct = acc.status === 'new' && status === 'using' && acc.uid && acc.douyinId;
  if (!direct && (status === 'new' || status === 'using')) {
    openStatusDouyinForm(acc, status);
    return;
  }
  try {
    await applyStatus(acc, status);
  } catch (err) {
    toast(err.message, 'err');
  }
}

async function applyStatus(acc, status, extra = {}) {
  const body = { ...accountPayload(acc), ...extra, status };
  if (isDeregisterStatus(status)) body.deregisterHours = acc.deregisterHours || 168;
  else body.deregisterHours = 0;
  const updated = await api(`/accounts/${encodeURIComponent(acc.id)}`, { method: 'PUT', body });
  const label = statusOf(status).label;
  if (updated.deregisterDeadline) {
    const remain = remainInfo(updated.deregisterDeadline);
    toast(`已改为「${label}」，${remain ? remain.text : '开始倒计时'}`, 'ok');
  } else {
    toast(`状态已改为「${label}」`, 'ok');
  }
  await refreshMeta();
  await reloadCurrent();
  return updated;
}

// 改为新号/正在使用时，弹窗确认抖音名、抖音号、UID（值可以和原来一样）
function openStatusDouyinForm(acc, status) {
  const label = statusOf(status).label;
  showModal({
    title: `改为「${label}」`,
    subtitle: '填写/确认抖音信息，可以和原来一样',
    body: `
      <label class="field"><span>抖音名</span><input id="sd-name" value="${esc(acc.douyinName)}" autocomplete="off"></label>
      <label class="field"><span>抖音号</span><input id="sd-douyinId" value="${esc(acc.douyinId)}" autocomplete="off"></label>
      <label class="field"><span>UID</span><input id="sd-uid" value="${esc(acc.uid)}" autocomplete="off"></label>`,
    footer: `<button class="btn btn-ghost" data-cancel>取消</button>
             <button class="btn btn-primary" data-save>${icon('check')}保存并切换</button>`,
    onMount: (modal, closeFn) => {
      modal.querySelector('[data-cancel]').addEventListener('click', closeFn);
      modal.querySelector('[data-save]').addEventListener('click', async (e) => {
        const douyinName = modal.querySelector('#sd-name').value.trim();
        const douyinId = modal.querySelector('#sd-douyinId').value.trim();
        const uid = modal.querySelector('#sd-uid').value.trim();
        if (!douyinId) return toast('请填写抖音号', 'warn');
        if (!uid) return toast('请填写 UID', 'warn');
        const btn = e.currentTarget;
        btn.disabled = true;
        try {
          await applyStatus(acc, status, { douyinName, douyinId, uid });
          closeFn();
        } catch (err) {
          toast(err.message, 'err');
          btn.disabled = false;
        }
      });
    },
  });
}

async function reloadCurrent() {
  if (state.view === 'accounts') await loadAccounts({ keepSelection: true, preserveScroll: true });
  else await loadRecordTab();
}

/* ---------------- 筛选 ---------------- */

$('#filter-form').addEventListener('submit', (e) => {
  e.preventDefault();
  state.filters = {
    cardNo: $('#f-cardNo').value.trim(),
    ownerName: $('#f-ownerName').value.trim(),
    realName: $('#f-realName').value.trim(),
    team: state.filters.team,
    status: state.filters.status,
  };
  state.page = 1;
  loadAccounts();
});

$('#btn-reset').addEventListener('click', () => {
  ['#f-cardNo', '#f-ownerName', '#f-realName'].forEach((sel) => { $(sel).value = ''; });
  state.filters = { cardNo: '', ownerName: '', realName: '', team: '', status: '' };
  renderFilters();
  state.page = 1;
  loadAccounts();
});

$('#status-chips').addEventListener('click', (e) => {
  const btn = e.target.closest('[data-status]');
  if (!btn) return;
  state.filters.status = btn.dataset.status;
  state.page = 1;
  renderFilters();
  loadAccounts();
});

$('#team-chips').addEventListener('click', (e) => {
  const btn = e.target.closest('[data-team]');
  if (!btn) return;
  state.filters.team = btn.dataset.team;
  state.page = 1;
  renderFilters();
  loadAccounts();
});

$('#page-size').addEventListener('change', (e) => {
  state.pageSize = Number(e.target.value);
  localStorage.setItem('tb_pageSize', String(state.pageSize));
  state.page = 1;
  loadAccounts();
});

$('#page-prev').addEventListener('click', () => { if (state.page > 1) { state.page--; loadAccounts(); } });
$('#page-next').addEventListener('click', () => {
  const maxPage = Math.max(1, Math.ceil(state.total / state.pageSize));
  if (state.page < maxPage) { state.page++; loadAccounts(); }
});
$('#page-numbers').addEventListener('click', (e) => {
  const btn = e.target.closest('[data-page]');
  if (!btn) return;
  state.page = Number(btn.dataset.page);
  loadAccounts();
});
$('#page-jump').addEventListener('change', (e) => {
  const maxPage = Math.max(1, Math.ceil(state.total / state.pageSize));
  const n = Math.min(maxPage, Math.max(1, Number(e.target.value) || 1));
  state.page = n;
  loadAccounts();
});

/* ---------------- 图例开关 ---------------- */

function applyTint() {
  $('#account-table').classList.toggle('tint-card', state.tintCard);
  $('#account-table').classList.toggle('tint-dy', state.tintDy);
}
$('#toggle-card').addEventListener('change', (e) => {
  state.tintCard = e.target.checked;
  localStorage.setItem('tb_tintCard2', state.tintCard ? '1' : '0');
  applyTint();
});
$('#toggle-dy').addEventListener('change', (e) => {
  state.tintDy = e.target.checked;
  localStorage.setItem('tb_tintDy2', state.tintDy ? '1' : '0');
  applyTint();
});
$('#toggle-card').checked = state.tintCard;
$('#toggle-dy').checked = state.tintDy;

/* ---------------- 账号表单 ---------------- */

function accountFormHtml(a) {
  const teams = [...new Set([...(state.meta.teams || []), a?.team].filter((t) => t))];
  const teamOptions = [`<option value="">未分团</option>`]
    .concat(teams.map((t) => `<option value="${esc(t)}" ${a?.team === t ? 'selected' : ''}>${esc(t)}</option>`))
    .join('');
  const sourceList = [...new Set([...(state.meta.sources || []), a?.source].filter((s) => s))];
  const hostList = [...new Set([...(state.meta.hosts || []), a?.host].filter((h) => h))];
  const statusOptions = (state.meta.statuses || [])
    .map((s) => `<option value="${esc(s.key)}" ${(a?.status || 'using') === s.key ? 'selected' : ''}>${esc(s.label)}</option>`)
    .join('');
  const tracked = a ? isDeregisterStatus(a.status) : false;
  const hours = a?.deregisterHours || 168;

  return `
    <div class="form-section card">
      <div class="form-section-title">${icon('card')}卡信息 <span class="hint">手机卡本身的信息</span></div>
      <div class="form-grid">
        <label class="field"><span>手机卡号</span><input id="a-cardNo" value="${esc(a?.cardNo)}" placeholder="例如 13900000000" autocomplete="off"></label>
        <label class="field"><span>号卡实名人</span><input id="a-ownerName" value="${esc(cleanOwnerName(a?.ownerName))}" placeholder="号卡实名人" autocomplete="off"></label>
        <label class="field"><span>来源</span><input id="a-source" list="dl-sources" value="${esc(a?.source)}" placeholder="营业厅 / 代办 / 自购" autocomplete="off"><datalist id="dl-sources">${sourceList.map((s) => `<option value="${esc(s)}">`).join('')}</datalist></label>
        <label class="field"><span>位置</span><input id="a-location" value="${esc(a?.location)}" placeholder="例如 A区-3号手机" autocomplete="off"></label>
      </div>
    </div>
    <div class="form-section dy">
      <div class="form-section-title">${icon('douyin')}抖音信息 <span class="hint">账号与状态</span></div>
      <div class="form-grid">
        <label class="field"><span>抖音实名</span><input id="a-realName" value="${esc(a?.realName)}" autocomplete="off"></label>
        <label class="field"><span>抖音名</span><input id="a-douyinName" value="${esc(a?.douyinName)}" autocomplete="off"></label>
        <label class="field"><span>UID</span><input id="a-uid" value="${esc(a?.uid)}" autocomplete="off"></label>
        <label class="field"><span>抖音号</span><input id="a-douyinId" value="${esc(a?.douyinId)}" autocomplete="off"></label>
        <label class="field"><span>公会</span><input id="a-guild" value="${esc(a?.guild)}" autocomplete="off"></label>
        <label class="field"><span>账号状态</span><select id="a-status">${statusOptions}</select></label>
        <label class="field"><span>所属团队</span><select id="a-team">${teamOptions}</select></label>
        <label class="field"><span>账号主持</span><input id="a-host" list="dl-hosts" value="${esc(a?.host)}" autocomplete="off"><datalist id="dl-hosts">${hostList.map((h) => `<option value="${esc(h)}">`).join('')}</datalist></label>
        <label class="field span2"><span>备注</span><textarea id="a-remark" placeholder="可选">${esc(a?.remark)}</textarea></label>
      </div>
      <p class="form-hint hidden" id="a-douyin-hint">状态为「新号 / 正在使用」时，必须填写抖音号和 UID（允许与其他账号重复）。</p>
    </div>
    <div class="form-section ${tracked ? '' : 'hidden'}" id="a-dereg-section">
      <div class="form-section-title">${icon('history')}注销倒计时 <span class="hint">已注销后开始计时，到期自动转「待注册」</span></div>
      <div class="form-grid">
        <label class="field">
          <span>剩余注销完成时间（小时）</span>
          <input type="number" id="a-deregHours" min="1" max="8760" step="1" value="${tracked ? hours : 168}">
        </label>
        <label class="field">
          <span>说明</span>
          <div class="dereg-note" id="a-dereg-note">默认 168 小时；修改数字会从当前时间重新计时。</div>
        </label>
      </div>
    </div>`;
}

function readAccountForm(modal) {
  const status = modal.querySelector('#a-status').value;
  const tracked = isDeregisterStatus(status);
  let hours = 168;
  if (tracked) {
    hours = Math.max(1, Math.min(8760, Math.round(Number(modal.querySelector('#a-deregHours').value) || 168)));
  }
  return {
    cardNo: modal.querySelector('#a-cardNo').value.trim(),
    ownerName: modal.querySelector('#a-ownerName').value.trim(),
    source: modal.querySelector('#a-source').value.trim(),
    location: modal.querySelector('#a-location').value.trim(),
    realName: modal.querySelector('#a-realName').value.trim(),
    douyinName: modal.querySelector('#a-douyinName').value.trim(),
    uid: modal.querySelector('#a-uid').value.trim(),
    douyinId: modal.querySelector('#a-douyinId').value.trim(),
    guild: modal.querySelector('#a-guild').value.trim(),
    status,
    team: modal.querySelector('#a-team').value.trim(),
    host: modal.querySelector('#a-host').value.trim(),
    remark: modal.querySelector('#a-remark').value.trim(),
    deregisterHours: tracked ? hours : 0,
  };
}

function updateDeregSection(modal, account) {
  const status = modal.querySelector('#a-status').value;
  const tracked = isDeregisterStatus(status);
  modal.querySelector('#a-dereg-section').classList.toggle('hidden', !tracked);
  if (!tracked) return;
  const input = modal.querySelector('#a-deregHours');
  if (!Number(input.value)) input.value = 168;
  const note = modal.querySelector('#a-dereg-note');
  if (account && account.deregisterDeadline) {
    const remain = remainInfo(account.deregisterDeadline);
    note.textContent = remain
      ? `当前${remain.text}（到期 ${fmtTime(account.deregisterDeadline)}）；修改上面的数字会从现在重新计时。`
      : '倒计时已到期，保存后将按当前设置重新计时。';
  } else {
    note.textContent = `标记为「已注销」后开始计时，${input.value} 小时后自动转为「待注册」。`;
  }
}

// 新号 / 正在使用必须填抖音号与 UID（允许重复），表单里做提示与空值高亮
function updateDouyinHint(modal) {
  const status = modal.querySelector('#a-status').value;
  const need = status === 'using' || status === 'new';
  modal.querySelector('#a-douyin-hint').classList.toggle('hidden', !need);
  ['#a-uid', '#a-douyinId'].forEach((sel) => {
    const input = modal.querySelector(sel);
    if (!input) return;
    input.classList.toggle('need', need && !input.value.trim());
  });
}

async function openAccountForm(idOrAccount, opts = {}) {
  let account = null;
  const isRecord = !!opts.recordKind;
  if (idOrAccount && typeof idOrAccount === 'object') {
    account = idOrAccount;
  } else if (idOrAccount) {
    try {
      account = await api(`/accounts/${encodeURIComponent(idOrAccount)}`);
    } catch (err) {
      toast(err.message, 'err');
      return;
    }
  }
  const isEdit = !!account;
  const recordLabel = opts.recordKind === 'reg' ? '新增账号记录' : '注销记录';
  showModal({
    title: isRecord ? `编辑${recordLabel} · ${account.cardNo || account.douyinName || ''}` : (isEdit ? `编辑账号 · ${account.cardNo || account.douyinName || ''}` : '新增账号'),
    subtitle: isRecord ? `${opts.recordKind === 'reg' ? '新增日期' : '注销日期'}：${opts.recordDate || '—'}` : (isEdit ? `创建于 ${fmtTime(account.createdAt)} · 更新于 ${fmtTime(account.updatedAt)}` : '手机卡信息与抖音信息可以分别填写，至少填一项'),
    width: 'wide',
    body: accountFormHtml(account),
    footer: `
      ${isEdit ? `<button class="btn btn-danger" data-del>${icon('trash')}删除</button>` : ''}
      <span class="left">${isRecord ? '只修改这条记录，不影响当前账号' : (isEdit ? '修改会留痕在操作记录里' : '保存后自动出现在列表对应位置')}</span>
      <button class="btn btn-ghost" data-cancel>取消</button>
      <button class="btn btn-primary" data-save>${icon('check')}保存</button>`,
    onMount: (modal, closeFn) => {
      const syncStatus = () => {
        updateDeregSection(modal, account);
        updateDouyinHint(modal);
      };
      modal.querySelector('#a-status').addEventListener('change', syncStatus);
      ['#a-uid', '#a-douyinId'].forEach((sel) => {
        modal.querySelector(sel)?.addEventListener('input', () => updateDouyinHint(modal));
      });
      modal.querySelector('#a-deregHours')?.addEventListener('input', () => {
        const note = modal.querySelector('#a-dereg-note');
        if (note && !(account && account.deregisterDeadline)) {
          note.textContent = `保存后从当前时间开始计时，${modal.querySelector('#a-deregHours').value || 168} 小时后自动转为「待注册」。`;
        }
      });
      syncStatus();

      modal.querySelector('[data-cancel]').addEventListener('click', closeFn);
      modal.querySelector('[data-del]')?.addEventListener('click', async () => {
        const ok = await confirmDialog({ title: '删除账号', text: `确定删除 <b>${esc(account.cardNo || account.douyinName)}</b> 吗？删除后不可恢复。`, okText: '删除', danger: true });
        if (!ok) return;
        try {
          if (isRecord) {
            await api(`/records/${opts.recordKind}/${encodeURIComponent(opts.recordId)}`, { method: 'DELETE' });
            toast('记录已删除', 'ok');
            closeFn();
            await loadRecordTab();
          } else {
            await api(`/accounts/${encodeURIComponent(account.id)}`, { method: 'DELETE' });
            toast('已删除', 'ok');
            closeFn();
            await reloadCurrent();
          }
        } catch (err) { toast(err.message, 'err'); }
      });
      modal.querySelector('[data-save]').addEventListener('click', async (e) => {
        const btn = e.currentTarget;
        const body = readAccountForm(modal);
        // 实名被手动改过就视为已更新，自动去掉「需更换实名」标记
        if (isEdit) {
          const realNameChanged = body.realName !== account.realName;
          body.realNameNeedChange = realNameChanged ? false : !!account.realNameNeedChange;
        } else {
          body.realNameNeedChange = false;
        }
        if (!body.cardNo && !body.douyinName && !body.uid && !body.douyinId) {
          toast('请至少填写手机卡号或抖音信息', 'warn');
          return;
        }
        if ((body.status === 'using' || body.status === 'new') && (!body.uid || !body.douyinId)) {
          toast('状态为「新号 / 正在使用」时，抖音号和 UID 必填（可与其他账号重复）', 'warn');
          modal.querySelector(!body.douyinId ? '#a-douyinId' : '#a-uid').focus();
          updateDouyinHint(modal);
          return;
        }
        btn.disabled = true;
        btn.textContent = '保存中…';
        try {
          if (isRecord) {
            await api(`/records/${opts.recordKind}/${encodeURIComponent(opts.recordId)}`, { method: 'PUT', body });
            toast('记录已保存', 'ok');
            closeFn();
            await loadRecordTab();
          } else if (isEdit) {
            await api(`/accounts/${encodeURIComponent(account.id)}`, { method: 'PUT', body });
            toast('已保存', 'ok');
            closeFn();
            await refreshMeta();
            await reloadCurrent();
          } else {
            await api('/accounts', { method: 'POST', body });
            toast('新增成功', 'ok');
            closeFn();
            await refreshMeta();
            await reloadCurrent();
          }
        } catch (err) {
          toast(err.message, 'err');
        } finally {
          btn.disabled = false;
          btn.innerHTML = `${icon('check')}保存`;
        }
      });
      setTimeout(() => modal.querySelector('#a-cardNo').focus(), 60);
    },
  });
}

async function removeAccount(id) {
  const acc = state.list.find((a) => a.id === id);
  const ok = await confirmDialog({
    title: '删除账号',
    text: `确定删除 <b>${esc(acc ? acc.cardNo || acc.douyinName : id)}</b> 吗？删除后不可恢复。`,
    okText: '删除',
    danger: true,
  });
  if (!ok) return;
  try {
    await api(`/accounts/${encodeURIComponent(id)}`, { method: 'DELETE' });
    state.selected.delete(id);
    toast('已删除', 'ok');
    await reloadCurrent();
  } catch (err) {
    toast(err.message, 'err');
  }
}

/* ---------------- 账号交接 ---------------- */

function handoverBody(ids) {
  const accounts = ids.map((id) => state.list.find((a) => a.id === id) || { id, cardNo: id });
  const teams = state.meta.teams || [];
  const hosts = state.meta.hosts || [];
  return `
    <div class="form-section card">
      <div class="form-section-title">${icon('users')}待交接账号 <span class="hint">${accounts.length} 个</span></div>
      <div class="handover-list">
        ${accounts.map((a) => `<span class="handover-chip"><b>${esc(a.cardNo || a.douyinName || a.id)}</b>${a.ownerName ? ' · ' + esc(ownerText(a.ownerName)) : ''}</span>`).join('')}
      </div>
    </div>
    <div class="form-grid">
      <label class="field">
        <span>目标团队</span>
        <select id="h-team">
          <option value="">保持不变</option>
          <option value="__none__">未分团（收回团队）</option>
          ${teams.map((t) => `<option value="${esc(t)}">${esc(t)}</option>`).join('')}
          <option value="__new__">＋ 新建团队…</option>
        </select>
      </label>
      <label class="field">
        <span>目标主持</span>
        <select id="h-host">
          <option value="">保持不变</option>
          <option value="__none__">清空主持</option>
          ${hosts.map((h) => `<option value="${esc(h)}">${esc(h)}</option>`).join('')}
          <option value="__new__">＋ 自定义主持…</option>
        </select>
      </label>
      <label class="field span2 hidden" id="h-newteam-wrap"><span>新团队名称</span><input id="h-newteam" placeholder="例如 四组"></label>
      <label class="field span2 hidden" id="h-newhost-wrap"><span>新主持名称</span><input id="h-newhost" placeholder="例如 小陈"></label>
      <label class="field span2"><span>备注（写入交接记录）</span><input id="h-remark" placeholder="可选，例如：整组转给二组"></label>
    </div>`;
}

function openHandover(ids) {
  const list = ids && ids.length ? ids : Array.from(state.selected);
  if (!list.length) {
    toast('请先勾选账号，或右键单行选择「账号交接」', 'warn');
    return;
  }
  showModal({
    title: '账号交接',
    subtitle: '交接会更新账号的所属团队与主持，并写入操作记录',
    width: 'wide',
    body: handoverBody(list),
    footer: `<span class="left">共 ${list.length} 个账号</span>
             <button class="btn btn-ghost" data-cancel>取消</button>
             <button class="btn btn-success" data-ok>${icon('transfer')}确认交接</button>`,
    onMount: (modal, closeFn) => {
      const teamSelect = modal.querySelector('#h-team');
      const hostSelect = modal.querySelector('#h-host');
      const newTeamWrap = modal.querySelector('#h-newteam-wrap');
      const newHostWrap = modal.querySelector('#h-newhost-wrap');
      teamSelect.addEventListener('change', () => newTeamWrap.classList.toggle('hidden', teamSelect.value !== '__new__'));
      hostSelect.addEventListener('change', () => newHostWrap.classList.toggle('hidden', hostSelect.value !== '__new__'));
      modal.querySelector('[data-cancel]').addEventListener('click', closeFn);
      const okBtn = modal.querySelector('[data-ok]');
      okBtn.addEventListener('click', async () => {
        let toTeam = teamSelect.value;
        let toHost = hostSelect.value;
        if (toTeam === '__new__') toTeam = modal.querySelector('#h-newteam').value.trim();
        if (toHost === '__new__') toHost = modal.querySelector('#h-newhost').value.trim();
        if (!toTeam && !toHost) {
          toast('请选择目标团队或目标主持（至少一项）', 'warn');
          return;
        }
        okBtn.disabled = true;
        okBtn.textContent = '交接中…';
        try {
          const res = await api('/handovers', {
            method: 'POST',
            body: { ids: list, toTeam, toHost, remark: modal.querySelector('#h-remark').value.trim() },
          });
          toast(`已交接 ${res.updated} 个账号`, 'ok');
          state.selected.clear();
          closeFn();
          await refreshMeta();
          await reloadCurrent();
        } catch (err) {
          toast(err.message, 'err');
        } finally {
          okBtn.disabled = false;
          okBtn.innerHTML = `${icon('transfer')}确认交接`;
        }
      });
    },
  });
}

/* ---------------- 操作记录：全部日志 ---------------- */

const LOG_TYPES = [
  ['all', '全部'], ['create', '新增'], ['update', '修改'], ['delete', '删除'], ['handover', '交接'],
];

function renderLogChips() {
  const box = $('#log-type-chips');
  if (!box) return;
  box.innerHTML = LOG_TYPES.map(([k, label]) =>
    `<button class="type-chip ${state.logs.type === k ? 'active' : ''}" data-log-type="${k}" type="button">${label}</button>`).join('');
}

async function loadLogs() {
  const body = $('#log-body');
  if (!body) return;
  body.innerHTML = `<tr><td colspan="5" style="color:var(--muted)">加载中…</td></tr>`;
  try {
    const qs = new URLSearchParams({ type: state.logs.type, page: state.logs.page, pageSize: state.logs.pageSize });
    if (state.logs.keyword) qs.set('keyword', state.logs.keyword);
    const data = await api(`/logs?${qs}`);
    state.logs.list = data.list || [];
    state.logs.total = data.total || 0;
    renderLogs();
  } catch (err) {
    body.innerHTML = `<tr><td colspan="5" style="color:#b91c1c">${esc(err.message)}</td></tr>`;
  }
}

function renderLogs() {
  const body = $('#log-body');
  const typeNames = Object.fromEntries(LOG_TYPES.map(([k, v]) => [k, v]));
  const rows = state.logs.list;
  const isAdmin = state.user && state.user.role === 'admin';
  body.innerHTML = rows.length ? rows.map((l) => `
    <tr>
      <td>${fmtTime(l.createdAt)}</td>
      <td><span class="type-badge">${esc(typeNames[l.type] || l.type)}</span></td>
      <td>${esc(l.operator)}</td>
      <td class="detail">${esc(l.detail)}</td>
      <td>${isAdmin ? `<button class="row-btn danger" data-del-log="${esc(l.id)}">删除</button>` : '<span class="dim">—</span>'}</td>
    </tr>`).join('') : `<tr><td colspan="5" style="color:var(--muted)">暂无记录</td></tr>`;
  const maxPage = Math.max(1, Math.ceil(state.logs.total / state.logs.pageSize));
  $('#log-total').textContent = `共 ${state.logs.total} 条`;
  $('#log-page-label').textContent = `${state.logs.page} / ${maxPage}`;
  $('#log-prev').disabled = state.logs.page <= 1;
  $('#log-next').disabled = state.logs.page >= maxPage;
  renderLogChips();
}

$('#log-body').addEventListener('click', async (e) => {
  const btn = e.target.closest('[data-del-log]');
  if (!btn) return;
  const ok = await confirmDialog({
    title: '删除操作记录',
    text: '删除后不可恢复，确定删除这条记录吗？（只删除记录，不会影响账号数据）',
    okText: '删除',
    danger: true,
  });
  if (!ok) return;
  try {
    await api(`/logs/${encodeURIComponent(btn.dataset.delLog)}`, { method: 'DELETE' });
    toast('记录已删除', 'ok');
    await loadLogs();
  } catch (err) {
    toast(err.message, 'err');
  }
});

$('#log-type-chips').addEventListener('click', (e) => {
  const chip = e.target.closest('[data-log-type]');
  if (!chip) return;
  state.logs.type = chip.dataset.logType;
  state.logs.page = 1;
  loadLogs();
});

$('#log-search-btn').addEventListener('click', () => {
  state.logs.keyword = $('#log-keyword').value.trim();
  state.logs.page = 1;
  loadLogs();
});
$('#log-keyword').addEventListener('keydown', (e) => {
  if (e.key === 'Enter') $('#log-search-btn').click();
});
$('#log-prev').addEventListener('click', () => { if (state.logs.page > 1) { state.logs.page--; loadLogs(); } });
$('#log-next').addEventListener('click', () => {
  const maxPage = Math.max(1, Math.ceil(state.logs.total / state.logs.pageSize));
  if (state.logs.page < maxPage) { state.logs.page++; loadLogs(); }
});

/* ---------------- 操作记录：新增账号记录 / 账号注销记录 ---------------- */

function renderRecordTable(kind) {
  const st = state[kind];
  const isReg = kind === 'reg';
  const cols = ['序号', isReg ? '新增日期' : '注销日期', '手机卡号', '号卡实名人', '抖音实名', '抖音名', 'UID', '抖音号', '公会', '账号状态', '所属团队', '账号主持', '操作', '创建时间'];
  const startIdx = (st.page - 1) * st.pageSize;
  const rows = (st.list || []).map((rec, i) => {
    const a = rec.account;
    const s = statusOf(a.status);
    const rgb = hexToRgb(s.color);
    return `<tr data-id="${esc(rec.id)}">
      <td class="c-idx">${startIdx + i + 1}</td>
      <td class="c-date">${esc(rec.date)}</td>
      <td class="mono">${esc(a.cardNo) || '—'}</td>
      <td>${esc(ownerText(a.ownerName)) || '—'}</td>
      <td>${esc(a.realName) || '—'}${a.realNameNeedChange ? ' <span class="rn-flag">○ 需更换实名</span>' : ''}</td>
      <td>${esc(a.douyinName) || '—'}</td>
      <td class="mono">${esc(a.uid) || '—'}</td>
      <td class="mono">${esc(a.douyinId) || '—'}</td>
      <td>${esc(a.guild) || '—'}</td>
      <td><span class="pill" style="--c:${esc(s.color)};--c-rgb:${rgb};--c-ink:${themeInk(s.color)}"><i></i>${esc(s.label)}</span></td>
      <td>${a.team ? `<span style="color:${tagColor(a.team)}">${esc(a.team)}</span>` : '<span class="team-tag none">未分团</span>'}</td>
      <td>${a.host ? `<span style="color:${tagColor(a.team || a.host)}">${esc(a.host)}</span>` : '—'}</td>
      <td class="c-ops">
        <div class="row-actions">
          <button class="row-btn" data-edit-rec="${esc(rec.id)}">${icon('edit')}编辑</button>
          <button class="row-btn danger" data-del-rec="${esc(rec.id)}">${icon('trash')}删除</button>
        </div>
      </td>
      <td class="dim">${esc(fmtTime(a.createdAt))}</td>
    </tr>`;
  }).join('');
  const table = $(`#${kind}-table`);
  table.innerHTML = `<thead><tr>${cols.map((c, i) => `<th${i === 0 ? ' class="c-idx"' : ''}>${c}</th>`).join('')}</tr></thead>
    <tbody>${rows || `<tr><td colspan="${cols.length}" style="color:var(--muted);padding:22px;text-align:center">暂无记录</td></tr>`}</tbody>`;
  const maxPage = Math.max(1, Math.ceil(st.total / st.pageSize));
  $(`#${kind}-total`).textContent = `共 ${st.total} 条`;
  $(`#${kind}-page-label`).textContent = `${st.page} / ${maxPage}`;
  $(`#${kind}-prev`).disabled = st.page <= 1;
  $(`#${kind}-next`).disabled = st.page >= maxPage;
}

async function loadRecords(kind) {
  const st = state[kind];
  const kwEl = $(`#${kind}-keyword`);
  if (kwEl) st.keyword = kwEl.value.trim();
  try {
    const qs = new URLSearchParams({ page: st.page, pageSize: st.pageSize });
    if (st.keyword) qs.set('keyword', st.keyword);
    const data = await api(`/records/${kind}?${qs}`);
    st.list = data.list || [];
    st.total = data.total || 0;
    st.page = data.page || 1;
    renderRecordTable(kind);
  } catch (err) {
    if (err.code !== 1004) toast(err.message, 'err');
  }
}

function bindRecordPager(kind) {
  const st = state[kind];
  $(`#${kind}-prev`).addEventListener('click', () => { if (st.page > 1) { st.page--; loadRecords(kind); } });
  $(`#${kind}-next`).addEventListener('click', () => {
    const maxPage = Math.max(1, Math.ceil(st.total / st.pageSize));
    if (st.page < maxPage) { st.page++; loadRecords(kind); }
  });
  $(`#${kind}-search-btn`).addEventListener('click', () => { st.page = 1; loadRecords(kind); });
  $(`#${kind}-keyword`).addEventListener('keydown', (e) => { if (e.key === 'Enter') { st.page = 1; loadRecords(kind); } });
  $(`#${kind}-table`).addEventListener('click', async (e) => {

    const edit = e.target.closest('[data-edit-rec]');
    if (edit) {
      const item = st.list.find((r) => r.id === edit.dataset.editRec);
      if (item) openAccountForm(item.account, { recordKind: kind, recordId: item.id, recordDate: item.date });
      return;
    }
    const del = e.target.closest('[data-del-rec]');
    if (!del) return;
    const item = st.list.find((r) => r.id === del.dataset.delRec);
    if (!item) return;
    const ok = await confirmDialog({
      title: `删除${kind === 'reg' ? '新增账号记录' : '注销记录'}`,
      text: `确定删除 <b>${esc(item.account.cardNo || item.account.douyinName || item.id)}</b> 的这条记录吗？只删记录，不影响账号。`,
      okText: '删除',
      danger: true,
    });
    if (!ok) return;
    try {
      await api(`/records/${kind}/${encodeURIComponent(item.id)}`, { method: 'DELETE' });
      toast('记录已删除', 'ok');
      await loadRecords(kind);
    } catch (err) { toast(err.message, 'err'); }
  });
}

bindRecordPager('dereg');
bindRecordPager('reg');
/* ---------------- 导出 ---------------- */

async function downloadPost(url, body, fallbackName) {
  const res = await fetch(url, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + state.token },
    body: JSON.stringify(body),
  });
  if (!res.ok) {
    let msg = '导出失败';
    try { const j = await res.json(); msg = j.msg || msg; } catch (e) { /* 忽略 */ }
    throw new Error(msg);
  }
  const blob = await res.blob();
  return downloadBlob(blob, fallbackName);
}

function openExportDialog() {
  const statuses = state.meta.statuses || [];
  let kind = 'accounts';
  let recordCounts = { dereg: null, reg: null };

  showModal({
    title: '导出 Excel',
    subtitle: '勾选要导出的表，样式与页面一致，可先预览',
    width: 'wide',
    body: `
      <div class="export-tables">
        <label class="check-line"><input type="checkbox" data-table="accounts" checked> <b>账号管理</b><span class="muted" id="cnt-accounts"></span></label>
        <label class="check-line"><input type="checkbox" data-table="reg"> <b>新增账号记录</b><span class="muted" id="cnt-reg"></span></label>
        <label class="check-line"><input type="checkbox" data-table="dereg"> <b>账号注销记录</b><span class="muted" id="cnt-dereg"></span></label>
      </div>
      <label class="check-line"><input type="checkbox" id="export-style" checked> 保留文字颜色和底色样式（状态底色、团队/主持颜色、需更换实名）</label>
      <div class="sub-tabs" id="export-tabs">
        <button class="sub-tab active" data-export-kind="accounts" type="button">账号管理</button>
        <button class="sub-tab" data-export-kind="reg" type="button">新增账号记录</button>
        <button class="sub-tab" data-export-kind="dereg" type="button">账号注销记录</button>
      </div>
      <div class="export-preview" id="export-preview"><p class="muted">加载中…</p></div>`,
    footer: `<button class="btn btn-ghost" data-cancel>取消</button>
             <button class="btn btn-primary" data-export>${icon('download')}导出 .xlsx</button>`,
    onMount: (modal, closeFn) => {
      const preview = modal.querySelector('#export-preview');
      modal.querySelector('#cnt-accounts').textContent = `（${state.total} 条）`;

      const paint = (rows, isRecord) => {
        const head = ['序号', ...(isRecord ? ['日期'] : []), '手机卡号', '号卡实名人', '抖音实名', '抖音名', 'UID', '抖音号', '公会', '状态', '团队', '主持'];
        const body = rows.map((a, i) => {
          const st = statusOf(a.status);
          const tint = statusTint(a.status);
          const teamColor = a.team ? tagColor(a.team) : '';
          const hostColor = a.host ? tagColor(a.team || a.host) : '';
          return `<tr style="--st-rgb:${hexToRgb(tint.color)};--st-alpha:${tint.alpha}">
            <td class="c-card">${i + 1}</td>
            ${isRecord ? `<td class="c-date">${esc(a.__date || '')}</td>` : ''}
            <td class="c-card mono">${esc(a.cardNo) || '—'}</td>
            <td class="c-card">${esc(ownerText(a.ownerName)) || '—'}</td>
            <td class="c-dy">${esc(a.realName) || '—'}${a.realNameNeedChange ? ' <span class="rn-flag">○ 需更换实名</span>' : ''}</td>
            <td class="c-dy">${esc(a.douyinName) || '—'}</td>
            <td class="c-dy mono">${esc(a.uid) || '—'}</td>
            <td class="c-dy mono">${esc(a.douyinId) || '—'}</td>
            <td class="c-dy">${esc(a.guild) || '—'}</td>
            <td><span class="pill" style="--c:${esc(st.color)};--c-rgb:${hexToRgb(st.color)};--c-ink:${themeInk(st.color)}"><i></i>${esc(st.label)}</span></td>
            <td>${a.team ? `<span style="color:${teamColor}">${esc(a.team)}</span>` : '—'}</td>
            <td>${a.host ? `<span style="color:${hostColor}">${esc(a.host)}</span>` : '—'}</td>
          </tr>`;
        }).join('');
        preview.innerHTML = `<table class="grid tint-card tint-dy export-grid">
          <thead><tr>${head.map((h) => `<th>${h}</th>`).join('')}</tr></thead>
          <tbody>${body || `<tr><td colspan="${head.length}" class="dim" style="padding:16px;text-align:center">暂无数据</td></tr>`}</tbody>
        </table>`;
      };

      const loadPreview = async (k) => {
        kind = k;
        preview.innerHTML = '<p class="muted" style="padding:12px">加载中…</p>';
        try {
          if (k === 'accounts') {
            paint(state.list.slice(0, 8), false);
          } else {
            const data = await api(`/records/${k}?pageSize=8`);
            const rows = (data.list || []).map((r) => ({ ...r.account, __date: r.date }));
            paint(rows, true);
          }
        } catch (err) {
          preview.innerHTML = `<p class="muted" style="padding:12px">${esc(err.message)}</p>`;
        }
      };

      modal.querySelector('#export-tabs').addEventListener('click', (e) => {
        const b = e.target.closest('[data-export-kind]');
        if (!b) return;
        modal.querySelectorAll('#export-tabs .sub-tab').forEach((x) => x.classList.toggle('active', x === b));
        loadPreview(b.dataset.exportKind);
      });

      const checkboxes = [...modal.querySelectorAll('[data-table]')];
      checkboxes.forEach((cb) => cb.addEventListener('change', () => {
        const any = checkboxes.some((x) => x.checked);
        modal.querySelector('[data-export]').disabled = !any;
      }));

      modal.querySelector('[data-cancel]').addEventListener('click', closeFn);
      modal.querySelector('[data-export]').addEventListener('click', async (e) => {
        const tables = checkboxes.filter((x) => x.checked).map((x) => x.dataset.table);
        if (!tables.length) return toast('请至少勾选一个表', 'warn');
        const btn = e.currentTarget;
        btn.disabled = true;
        btn.textContent = '导出中…';
        try {
          const body = {
            tables,
            style: modal.querySelector('#export-style').checked,
            tints: state.statusTints,
            cardNo: state.filters.cardNo || '',
            ownerName: state.filters.ownerName || '',
            realName: state.filters.realName || '',
            team: state.filters.team || '',
            status: state.filters.status || '',
          };
          const name = await downloadPost('/api/export/styled', body, `团播账号导出_${Date.now()}.xlsx`);
          toast(`已导出 ${name}`, 'ok');
          closeFn();
        } catch (err) {
          toast(err.message, 'err');
        } finally {
          btn.disabled = false;
          btn.innerHTML = `${icon('download')}导出 .xlsx`;
        }
      });

      // 记录条数
      api('/records/dereg?pageSize=1').then((d) => { recordCounts.dereg = d.total; modal.querySelector('#cnt-dereg').textContent = `（${d.total} 条）`; }).catch(() => {});
      api('/records/reg?pageSize=1').then((d) => { recordCounts.reg = d.total; modal.querySelector('#cnt-reg').textContent = `（${d.total} 条）`; }).catch(() => {});

      loadPreview('accounts');
    },
  });
}

async function exportAccounts() {
  const btn = $('#btn-export');
  btn.disabled = true;
  try {
    const qs = queryString({ type: 'accounts' });
    const name = await downloadFile(`/api/export?${qs}`, `团播账号_${Date.now()}.xlsx`);
    toast(`已导出 ${name}`, 'ok');
  } catch (err) {
    toast(err.message, 'err');
  } finally {
    btn.disabled = false;
  }
}

async function exportRecords() {
  const btn = $('#btn-records-export');
  btn.disabled = true;
  try {
    let qs;
    if (state.recordTab === 'all') {
      qs = new URLSearchParams({ type: 'logs', logType: state.logs.type, keyword: state.logs.keyword });
    } else if (state.recordTab === 'dereg') {
      qs = new URLSearchParams({ type: 'dereg-records', keyword: state.dereg.keyword || '' });
    } else {
      qs = new URLSearchParams({ type: 'register-records', keyword: state.reg.keyword || '' });
    }
    const name = await downloadFile(`/api/export?${qs}`, `团播记录_${Date.now()}.xlsx`);
    toast(`已导出 ${name}`, 'ok');
  } catch (err) {
    toast(err.message, 'err');
  } finally {
    btn.disabled = false;
  }
}

/* ---------------- 待注销 / 待注册 纯文本导出 ---------------- */

async function fetchPendingAccounts() {
  const out = [];
  const qs = new URLSearchParams({ statusIn: 'wait_reg,wait_del,wait_real', sort: 'default', pageSize: '500' });
  for (let page = 1; page <= 20; page++) {
    qs.set('page', String(page));
    const data = await api(`/accounts?${qs}`);
    const list = data.list || [];
    out.push(...list);
    if (!list.length || out.length >= (data.total || 0)) break;
  }
  return out;
}

const PENDING_STATUS_ORDER = ['wait_reg', 'wait_del', 'wait_real'];

function buildPendingText(accounts) {
  // 同一状态只写一次「状态：」，下面连续列卡号行；换状态时用一行 ========= 分隔
  const groups = new Map();
  accounts.forEach((a) => {
    if (!groups.has(a.status)) groups.set(a.status, []);
    groups.get(a.status).push(a);
  });
  const keys = [...groups.keys()].sort((x, y) => {
    const ix = PENDING_STATUS_ORDER.indexOf(x);
    const iy = PENDING_STATUS_ORDER.indexOf(y);
    return (ix < 0 ? 99 : ix) - (iy < 0 ? 99 : iy);
  });
  return keys.map((key) => {
    const list = groups.get(key);
    const lines = [`状态：${statusOf(key).label}`];
    list.forEach((a) => lines.push(`卡号：${a.cardNo || ''}    抖音实名：${a.realName || ''}`));
    return lines.join('\n');
  }).join('\n=========\n');
}

async function openTextExport() {
  let accounts = [];
  try {
    accounts = await fetchPendingAccounts();
  } catch (err) {
    toast(err.message, 'err');
    return;
  }
  let tab = 'all';
  const filtered = () => (tab === 'all' ? accounts : accounts.filter((a) => a.status === tab));
  const countOf = (status) => accounts.filter((a) => a.status === status).length;

  showModal({
    title: '导出待注册 / 待注销 / 待实名文本',
    subtitle: '纯文本格式，下面的内容可以直接编辑，再复制或下载',
    width: 'wide',
    body: `
      <div class="te-tabs" id="te-tabs">
        <button class="type-chip active" data-te="all" type="button">全部（${accounts.length}）</button>
        <button class="type-chip" data-te="wait_reg" type="button">待注册（${countOf('wait_reg')}）</button>
        <button class="type-chip" data-te="wait_del" type="button">待注销（${countOf('wait_del')}）</button>
        <button class="type-chip" data-te="wait_real" type="button">待实名（${countOf('wait_real')}）</button>
      </div>
      <textarea id="te-text" class="te-text" spellcheck="false"></textarea>
      <p class="muted" id="te-stat"></p>`,
    footer: `<button class="btn btn-ghost" data-cancel>关闭</button>
             <button class="btn btn-ghost" data-download>${icon('download')}下载 .txt</button>
             <button class="btn btn-primary" data-copy>${icon('check')}一键复制</button>`,
    onMount: (modal, closeFn) => {
      const ta = modal.querySelector('#te-text');
      const stat = modal.querySelector('#te-stat');
      const update = () => {
        const list = filtered();
        ta.value = buildPendingText(list);
        stat.textContent = list.length
          ? `当前显示 ${list.length} 条（全部：待注册 ${countOf('wait_reg')} / 待注销 ${countOf('wait_del')} / 待实名 ${countOf('wait_real')}）`
          : '当前筛选下没有账号';
        modal.querySelectorAll('[data-te]').forEach((b) => b.classList.toggle('active', b.dataset.te === tab));
      };
      modal.querySelector('#te-tabs').addEventListener('click', (e) => {
        const b = e.target.closest('[data-te]');
        if (!b) return;
        tab = b.dataset.te;
        update();
      });
      modal.querySelector('[data-cancel]').addEventListener('click', closeFn);
      modal.querySelector('[data-copy]').addEventListener('click', async () => {
        const text = ta.value;
        if (!text) return toast('没有可复制的内容', 'warn');
        try {
          await navigator.clipboard.writeText(text);
        } catch (_) {
          ta.select();
          document.execCommand('copy');
          ta.setSelectionRange(0, 0);
        }
        toast(`已复制 ${text.length} 个字符`, 'ok');
      });
      modal.querySelector('[data-download]').addEventListener('click', () => {
        const blob = new Blob(['\uFEFF' + ta.value], { type: 'text/plain;charset=utf-8' });
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = `待注册待注销待实名_${new Date().toISOString().slice(0, 10)}.txt`;
        document.body.appendChild(a);
        a.click();
        a.remove();
        setTimeout(() => URL.revokeObjectURL(url), 3000);
        toast('已下载 .txt', 'ok');
      });
      update();
    },
  });
}

/* ---------------- 设置 ---------------- */

function openSettings(tab = 'password') {
  const isAdmin = state.user && state.user.role === 'admin';
  const nav = [
    ['password', 'key', '修改密码'],
    ['tints', 'douyin', '状态颜色'],
    ['teams', 'team', '团队管理'],
    ...(isAdmin ? [['users', 'users', '用户管理'], ['backup', 'download', '备份与恢复']] : []),
    ['about', 'info', '关于系统'],
  ];
  showModal({
    title: '系统设置',
    subtitle: `当前登录：${esc(state.user?.username || '')}`,
    width: 'wide',
    body: `
      <div class="settings-grid">
        <div class="settings-nav">
          ${nav.map(([k, ic, label]) => `<button data-tab="${k}" class="${k === tab ? 'active' : ''}">${icon(ic)}${label}</button>`).join('')}
        </div>
        <div class="settings-pane" id="settings-pane"></div>
      </div>`,
    footer: `<button class="btn btn-ghost" data-cancel>关闭</button>`,
    onMount: (modal, closeFn) => {
      modal.querySelector('[data-cancel]').addEventListener('click', closeFn);
      const pane = modal.querySelector('#settings-pane');
      const render = {
        password: () => {
          pane.innerHTML = `
            <h4>修改密码</h4>
            <p class="muted">修改后当前登录仍然有效，其他设备需要重新登录。</p>
            <label class="field"><span>原密码</span><input type="password" id="pw-old" autocomplete="current-password"></label>
            <label class="field"><span>新密码（8-64 位，字母+数字）</span><input type="password" id="pw-new" autocomplete="new-password"></label>
            <label class="field"><span>确认新密码</span><input type="password" id="pw-new2" autocomplete="new-password"></label>
            <div><button class="btn btn-primary" id="pw-save">${icon('check')}保存新密码</button></div>`;
          pane.querySelector('#pw-save').addEventListener('click', async (e) => {
            const btn = e.currentTarget;
            const oldPw = pane.querySelector('#pw-old').value;
            const newPw = pane.querySelector('#pw-new').value;
            const again = pane.querySelector('#pw-new2').value;
            if (newPw.length < 6) return toast('新密码至少 6 位', 'warn');
            if (newPw !== again) return toast('两次输入的新密码不一致', 'warn');
            btn.disabled = true;
            try {
              const res = await api('/auth/password', { method: 'POST', body: { oldPassword: oldPw, newPassword: newPw } });
              if (res && res.token) {
                state.token = res.token;
                localStorage.setItem('tb_token', res.token);
              }
              toast('密码已修改', 'ok');
              pane.querySelectorAll('input').forEach((i) => { i.value = ''; });
            } catch (err) {
              toast(err.message, 'err');
            } finally {
              btn.disabled = false;
            }
          });
        },
        tints: () => {
          const statuses = state.meta.statuses || [];
          const row = (s) => {
            const t = statusTint(s.key);
            const pct = Math.round(t.alpha * 100);
            return `<div class="tint-row" data-key="${esc(s.key)}">
              <span class="tint-name"><i style="background:${esc(s.color)}"></i>${esc(s.label)}</span>
              <input type="color" data-color value="${esc(t.color)}" title="底色颜色">
              <input type="range" data-alpha min="2" max="40" step="1" value="${pct}" title="深浅">
              <span class="tint-val" data-val>${pct}%</span>
              <span class="tint-preview" data-preview style="background:rgba(${hexToRgb(t.color)},${t.alpha})"></span>
              <button class="row-btn" data-reset>重置</button>
            </div>`;
          };
          pane.innerHTML = `
            <h4>抖音信息底色</h4>
            <p class="muted">只影响账号表里「抖音实名 / 抖音名 / UID / 抖音号 / 公会」这几列的底色。颜色和深浅改完立即生效，只记在当前浏览器，不动服务器数据。</p>
            <div class="tint-list" id="tint-list">${statuses.map(row).join('')}</div>
            <div style="margin-top:12px"><button class="btn btn-ghost" id="tint-reset-all">${icon('refresh')}全部恢复默认</button></div>`;
          const list = pane.querySelector('#tint-list');
          const syncRow = (rowEl) => {
            const key = rowEl.dataset.key;
            const color = rowEl.querySelector('[data-color]').value;
            const alpha = Math.max(0.02, Math.min(0.4, Number(rowEl.querySelector('[data-alpha]').value) / 100));
            state.statusTints[key] = { color, alpha };
            rowEl.querySelector('[data-val]').textContent = `${Math.round(alpha * 100)}%`;
            rowEl.querySelector('[data-preview]').style.background = `rgba(${hexToRgb(color)},${alpha})`;
            saveStatusTints();
            queueTintApply();
          };
          list.addEventListener('input', (e) => {
            const rowEl = e.target.closest('.tint-row');
            if (!rowEl) return;
            syncRow(rowEl);
          });
          list.addEventListener('click', (e) => {
            const btn = e.target.closest('[data-reset]');
            if (!btn) return;
            const rowEl = btn.closest('.tint-row');
            delete state.statusTints[rowEl.dataset.key];
            saveStatusTints();
            rowEl.outerHTML = row(statuses.find((s) => s.key === rowEl.dataset.key));
            queueTintApply();
          });
          pane.querySelector('#tint-reset-all').addEventListener('click', () => {
            state.statusTints = {};
            saveStatusTints();
            statuses.forEach((s) => {
              const el = list.querySelector(`.tint-row[data-key="${CSS.escape(s.key)}"]`);
              if (el) el.outerHTML = row(s);
            });
            queueTintApply();
            toast('已恢复默认颜色', 'ok');
          });
        },
        teams: async () => {
          pane.innerHTML = `
            <h4>团队管理</h4>
            <p class="muted">团队与主持一一对应；新建、改名、换主持都会立刻同步到账号表里对应账号的团队/主持。</p>
            <div class="inline-form">
              <input id="team-name" placeholder="团队名称">
              <input id="team-leader" placeholder="主持名">
              <button class="btn btn-primary" id="team-add">${icon('plus')}添加</button>
            </div>
            <div class="pane-list" id="team-list"><div class="pane-row"><span class="sub">加载中…</span></div></div>`;
          const list = pane.querySelector('#team-list');
          async function load() {
            try {
              const teams = await api('/teams/full');
              list.innerHTML = teams.length ? teams.map((t) => `
                <div class="pane-row">
                  <span class="grow"><b>${esc(t.name)}</b> <span class="sub">主持：${esc(t.leader) || '未设置'}</span></span>
                  <button class="btn btn-sm btn-ghost" data-edit-team="${esc(t.name)}">${icon('edit')}修改</button>
                  <button class="btn btn-sm btn-danger" data-del-team="${esc(t.name)}">删除</button>
                </div>`).join('')
                : `<div class="pane-row"><span class="sub">还没有团队，先添加一个</span></div>`;
            } catch (err) {
              list.innerHTML = `<div class="pane-row"><span class="sub">${esc(err.message)}</span></div>`;
            }
          }
          async function afterChange() {
            await load();
            await refreshMeta();
            if (state.view === 'accounts') await loadAccounts({ keepSelection: true, preserveScroll: true });
          }
          pane.querySelector('#team-add').addEventListener('click', async () => {
            const name = pane.querySelector('#team-name').value.trim();
            const leader = pane.querySelector('#team-leader').value.trim();
            if (!name) return toast('请输入团队名称', 'warn');
            if (!leader) return toast('请输入主持名', 'warn');
            try {
              await api('/teams', { method: 'POST', body: { name, leader } });
              pane.querySelector('#team-name').value = '';
              pane.querySelector('#team-leader').value = '';
              toast('已添加', 'ok');
              await afterChange();
            } catch (err) { toast(err.message, 'err'); }
          });
          list.addEventListener('click', async (e) => {
            const editBtn = e.target.closest('[data-edit-team]');
            if (editBtn) {
              const oldName = editBtn.dataset.editTeam;
              let team = { name: oldName, leader: '' };
              try {
                const teams = await api('/teams/full');
                team = teams.find((t) => t.name === oldName) || team;
              } catch (err) { /* 保持默认值 */ }
              showModal({
                title: '修改团队',
                subtitle: '改名或换主持后，会同步更新该团队下所有账号',
                body: `
                  <label class="field"><span>团队名称</span><input id="te-name" value="${esc(team.name)}" autocomplete="off"></label>
                  <label class="field"><span>主持名</span><input id="te-leader" value="${esc(team.leader)}" placeholder="填写主持" autocomplete="off"></label>`,
                footer: `<button class="btn btn-ghost" data-cancel>取消</button>
                         <button class="btn btn-primary" data-save>${icon('check')}保存</button>`,
                onMount: (modal, closeFn) => {
                  modal.querySelector('[data-cancel]').addEventListener('click', closeFn);
                  modal.querySelector('[data-save]').addEventListener('click', async () => {
                    const newName = modal.querySelector('#te-name').value.trim();
                    const leader = modal.querySelector('#te-leader').value.trim();
                    if (!newName) return toast('请输入团队名称', 'warn');
                    if (!leader) return toast('请输入主持名', 'warn');
                    const btn = modal.querySelector('[data-save]');
                    btn.disabled = true;
                    try {
                      const res = await api(`/teams/${encodeURIComponent(oldName)}`, { method: 'PUT', body: { name: newName, leader } });
                      toast(`已保存，同步 ${res.affected || 0} 个账号`, 'ok');
                      closeFn();
                      await afterChange();
                    } catch (err) {
                      toast(err.message, 'err');
                      btn.disabled = false;
                    }
                  });
                },
              });
              return;
            }
            const btn = e.target.closest('[data-del-team]');
            if (!btn) return;
            const name = btn.dataset.delTeam;
            const ok = await confirmDialog({ title: '删除团队', text: `确定删除团队 <b>${esc(name)}</b> 吗？只删除团队字典，不改账号上的团队字段。`, okText: '删除', danger: true });
            if (!ok) return;
            try {
              await api(`/teams/${encodeURIComponent(name)}`, { method: 'DELETE' });
              toast('已删除', 'ok');
              await afterChange();
            } catch (err) { toast(err.message, 'err'); }
          });
          load();
        },
        users: async () => {
          pane.innerHTML = `
            <h4>用户管理</h4>
            <p class="muted">操作员可以新增、修改、交接账号，但不能管理用户与团队。</p>
            <div class="inline-form">
              <input id="u-username" placeholder="用户名">
              <input id="u-name" placeholder="显示名">
              <input id="u-password" type="password" placeholder="初始密码">
              <select id="u-role"><option value="operator">操作员</option><option value="admin">管理员</option></select>
              <button class="btn btn-primary" id="u-add">${icon('plus')}添加</button>
            </div>
            <div class="pane-list" id="user-list"><div class="pane-row"><span class="sub">加载中…</span></div></div>`;
          const list = pane.querySelector('#user-list');
          async function load() {
            try {
              const users = await api('/users');
              list.innerHTML = users.map((u) => `
                <div class="pane-row">
                  <span class="avatar" style="width:24px;height:24px;font-size:11px">${esc((u.name || u.username).slice(0, 1).toUpperCase())}</span>
                  <span class="grow">${esc(u.name)} <span class="sub">@${esc(u.username)}</span></span>
                  <span class="role-badge ${u.role === 'admin' ? '' : 'op'}">${u.role === 'admin' ? '管理员' : '操作员'}</span>
                  ${u.disabled ? '<span class="role-badge op">已停用</span>' : ''}
                  <button class="btn btn-sm btn-ghost" data-reset="${esc(u.id)}">重置密码</button>
                  ${u.id === state.user?.id ? '' : `<button class="btn btn-sm ${u.disabled ? 'btn-success' : 'btn-ghost'}" data-toggle="${esc(u.id)}" data-disabled="${u.disabled ? '1' : '0'}">${u.disabled ? '启用' : '停用'}</button>`}
                  ${u.id === state.user?.id ? '' : `<button class="btn btn-sm btn-danger" data-del-user="${esc(u.id)}">删除</button>`}
                </div>`).join('');
            } catch (err) {
              list.innerHTML = `<div class="pane-row"><span class="sub">${esc(err.message)}</span></div>`;
            }
          }
          pane.querySelector('#u-add').addEventListener('click', async () => {
            const body = {
              username: pane.querySelector('#u-username').value.trim(),
              name: pane.querySelector('#u-name').value.trim(),
              password: pane.querySelector('#u-password').value,
              role: pane.querySelector('#u-role').value,
            };
            if (!body.username || !body.password) return toast('用户名和密码不能为空', 'warn');
            try {
              await api('/users', { method: 'POST', body });
              toast('用户已添加', 'ok');
              ['#u-username', '#u-name', '#u-password'].forEach((s) => { pane.querySelector(s).value = ''; });
              await load();
            } catch (err) { toast(err.message, 'err'); }
          });
          list.addEventListener('click', async (e) => {
            const reset = e.target.closest('[data-reset]');
            const toggle = e.target.closest('[data-toggle]');
            const del = e.target.closest('[data-del-user]');
            try {
              if (reset) {
                const pw = prompt('输入新的密码（6-64 位）：');
                if (!pw) return;
                await api(`/users/${encodeURIComponent(reset.dataset.reset)}`, { method: 'PUT', body: { password: pw } });
                toast('密码已重置', 'ok');
              } else if (toggle) {
                const disabled = toggle.dataset.disabled === '1';
                await api(`/users/${encodeURIComponent(toggle.dataset.toggle)}`, { method: 'PUT', body: { disabled: !disabled } });
                toast(!disabled ? '已停用' : '已启用', 'ok');
                await load();
              } else if (del) {
                const ok = await confirmDialog({ title: '删除用户', text: '删除后该用户无法再登录，确定继续？', okText: '删除', danger: true });
                if (!ok) return;
                await api(`/users/${encodeURIComponent(del.dataset.delUser)}`, { method: 'DELETE' });
                toast('已删除', 'ok');
                await load();
              }
            } catch (err) { toast(err.message, 'err'); }
          });
          load();
        },
        backup: async () => {
          pane.innerHTML = `
            <h4>备份与恢复</h4>
            <p class="muted">数据保存在服务端 <code>data\\db.json</code>，服务每小时自动备份一次（保留最近 40 份）。恢复会覆盖当前全部数据，恢复前会自动留一份「恢复前快照」。</p>
            <div class="pane-row">
              <span class="grow">当前数据</span>
              <button class="btn btn-sm btn-primary" id="bk-create">${icon('plus')}立即备份</button>
              <button class="btn btn-sm btn-ghost" id="bk-download">${icon('download')}下载当前数据</button>
            </div>
            <div class="pane-row">
              <span class="grow">从文件恢复（.json）</span>
              <input type="file" id="bk-file" class="file-input" accept=".json,application/json">
              <button class="btn btn-sm btn-danger" id="bk-restore-file">${icon('upload')}恢复</button>
            </div>
            <h4 style="margin-top:6px">备份记录</h4>
            <div class="pane-list" id="bk-list"><div class="pane-row"><span class="sub">加载中…</span></div></div>`;
          const list = pane.querySelector('#bk-list');
          async function loadList() {
            try {
              const backups = await api('/backups');
              list.innerHTML = backups.length ? backups.map((b) => `
                <div class="pane-row">
                  <span class="grow bk-name" title="${esc(b.name)}">${esc(b.name)}</span>
                  <span class="bk-size">${(b.size / 1024).toFixed(1)} KB</span>
                  <span class="sub">${fmtTime(b.time)}</span>
                  <button class="btn btn-sm btn-ghost" data-dl="${esc(b.name)}">下载</button>
                  <button class="btn btn-sm btn-warn" data-rs="${esc(b.name)}">恢复</button>
                  <button class="btn btn-sm btn-danger" data-rm="${esc(b.name)}">删除</button>
                </div>`).join('') : `<div class="pane-row"><span class="sub">还没有备份</span></div>`;
            } catch (err) {
              list.innerHTML = `<div class="pane-row"><span class="sub">${esc(err.message)}</span></div>`;
            }
          }
          pane.querySelector('#bk-create').addEventListener('click', async (e) => {
            const btn = e.currentTarget;
            btn.disabled = true;
            try {
              await api('/backup/create', { method: 'POST' });
              toast('已生成备份', 'ok');
              await loadList();
            } catch (err) { toast(err.message, 'err'); }
            finally { btn.disabled = false; }
          });
          pane.querySelector('#bk-download').addEventListener('click', async () => {
            try {
              const name = await downloadFile('/api/backup/export', '团播账号_备份.json');
              toast(`已下载 ${name}`, 'ok');
            } catch (err) { toast(err.message, 'err'); }
          });
          pane.querySelector('#bk-restore-file').addEventListener('click', async () => {
            const input = pane.querySelector('#bk-file');
            if (!input.files || !input.files.length) return toast('请先选择备份文件', 'warn');
            const ok = await confirmDialog({
              title: '从文件恢复',
              text: `将用 <b>${esc(input.files[0].name)}</b> 覆盖当前全部数据，恢复后需要重新登录。确定继续？`,
              okText: '恢复',
              danger: true,
            });
            if (!ok) return;
            try {
              await uploadFile('/backup/restore', input.files[0]);
              afterRestore();
            } catch (err) { toast(err.message, 'err'); }
          });
          list.addEventListener('click', async (e) => {
            const dl = e.target.closest('[data-dl]');
            const rs = e.target.closest('[data-rs]');
            const rm = e.target.closest('[data-rm]');
            try {
              if (dl) {
                const name = await downloadFile(`/api/backups/${encodeURIComponent(dl.dataset.dl)}`, dl.dataset.dl);
                toast(`已下载 ${name}`, 'ok');
              } else if (rs) {
                const ok = await confirmDialog({
                  title: '恢复备份',
                  text: `将用 <b>${esc(rs.dataset.rs)}</b> 覆盖当前全部数据，恢复后需要重新登录。确定继续？`,
                  okText: '恢复',
                  danger: true,
                });
                if (!ok) return;
                await api(`/backups/${encodeURIComponent(rs.dataset.rs)}/restore`, { method: 'POST' });
                afterRestore();
              } else if (rm) {
                const ok = await confirmDialog({ title: '删除备份', text: `确定删除 <b>${esc(rm.dataset.rm)}</b>？`, okText: '删除', danger: true });
                if (!ok) return;
                await api(`/backups/${encodeURIComponent(rm.dataset.rm)}`, { method: 'DELETE' });
                toast('已删除', 'ok');
                await loadList();
              }
            } catch (err) { toast(err.message, 'err'); }
          });
          loadList();
        },
        about: () => {
          pane.innerHTML = `
            <h4>关于系统</h4>
            <p class="muted">版本 v${esc(state.meta.version || '1.0.0')} · 前端与 Go 服务同源部署，安卓端使用同一套接口。</p>
            <div class="pane-row"><span class="grow">服务地址</span><span class="sub">${esc(location.origin)}</span></div>
            <div class="pane-row"><span class="grow">接口版本</span><span class="sub">/api v1</span></div>
            <div class="pane-row"><span class="grow">数据存储</span><span class="sub">服务端 data/db.json（自动备份）</span></div>
            <div class="pane-row"><span class="grow">安卓端</span><span class="sub">同一局域网内填写 ${esc(location.hostname)}:${esc(location.port)} 或扫码/搜索</span></div>
            <p class="muted">建议：把服务器电脑的局域网 IP 设为固定（或在路由器里按 MAC 做 DHCP 保留），并保持开机。</p>`;
        },
      };
      modal.querySelectorAll('[data-tab]').forEach((btn) => {
        btn.addEventListener('click', () => {
          modal.querySelectorAll('[data-tab]').forEach((b) => b.classList.toggle('active', b === btn));
          render[btn.dataset.tab]();
        });
      });
      render[tab]();
    },
  });
}

function afterRestore() {
  state.token = '';
  state.user = null;
  localStorage.removeItem('tb_token');
  state.modalStack.slice().forEach((m) => m.close());
  state.modalStack = [];
  toast('恢复成功，请重新登录', 'ok');
  showLogin();
}

/* ---------------- 顶部与工具栏绑定 ---------------- */

$('#btn-todo-add').addEventListener('click', openTodoCreate);
$('#btn-todo-settings').addEventListener('click', () => openTodoSettings());
$('#btn-todo-toggle').addEventListener('click', () => {
  const bar = $('#todo-bar');
  const collapsed = !bar.classList.contains('collapsed');
  bar.classList.toggle('collapsed', collapsed);
  localStorage.setItem('tb_todoCollapsed', collapsed ? '1' : '0');
  $('#btn-todo-toggle').setAttribute('aria-expanded', collapsed ? 'false' : 'true');
});
$('#todo-list').addEventListener('click', (e) => {
  const item = e.target.closest('[data-todo-id]');
  if (item) openTodoSettings(item.dataset.todoId);
});
applyTodoCollapse();

$('#btn-add').addEventListener('click', () => openAccountForm(null));
$('#btn-text-export').addEventListener('click', openTextExport);
$('#empty-add').addEventListener('click', () => openAccountForm(null));
$('#bulk-handover').addEventListener('click', () => openHandover());
$('#bulk-clear').addEventListener('click', () => { state.selected.clear(); renderTable(); });
$('#bulk-delete').addEventListener('click', async () => {
  const ids = Array.from(state.selected);
  if (!ids.length) return;
  const ok = await confirmDialog({ title: '批量删除', text: `确定删除选中的 <b>${ids.length}</b> 个账号吗？删除后不可恢复。`, okText: '删除', danger: true });
  if (!ok) return;
  try {
    const res = await api('/accounts/batch-delete', { method: 'POST', body: { ids } });
    toast(`已删除 ${res.deleted} 个账号`, 'ok');
    state.selected.clear();
    await loadAccounts();
  } catch (err) { toast(err.message, 'err'); }
});
$('#btn-export').addEventListener('click', openExportDialog);
$('#btn-records-export').addEventListener('click', exportRecords);
$('#btn-records-refresh').addEventListener('click', async () => {
  await refreshMeta();
  await loadRecordTab();
  toast('已刷新', 'ok');
});
$('#btn-refresh').addEventListener('click', async () => {
  await refreshMeta();
  await loadAccounts({ keepSelection: true, preserveScroll: true });
  toast('已刷新', 'ok');
});
$('#btn-settings').addEventListener('click', () => openSettings('password'));
$('#btn-theme').addEventListener('click', toggleTheme);
$('#btn-theme-login').addEventListener('click', toggleTheme);

/* ---------------- 自动刷新（倒计时 / 状态变化） ---------------- */

// 待办栏每分钟同步一次（多个人同时登记/勾选完成时能看到）
setInterval(() => {
  if (document.visibilityState !== 'visible' || !state.token || state.modalStack.length) return;
  loadTodos();
}, 60000);

// 5 分钟静默刷新一次（只刷账号列表，保持滚动位置）；操作记录不自动刷新
setInterval(() => {
  if (document.visibilityState !== 'visible' || !state.token || state.modalStack.length) return;
  if (state.view !== 'accounts') return;
  loadAccounts({ keepSelection: true, preserveScroll: true });
}, 300000);

/* ---------------- 初始化 ---------------- */

async function init() {
  updateThemeButtons();
  $('#login-server').textContent = location.host;
  $('#login-username').value = localStorage.getItem('tb_username') || 'admin';
  if (!state.token) {
    showLogin();
    return;
  }
  try {
    const me = await api('/auth/me');
    state.user = me.user;
    showApp();
    await bootstrap();
  } catch (err) {
    state.token = '';
    localStorage.removeItem('tb_token');
    showLogin();
    if (err.code !== 1004) toast(err.message, 'err');
  }
}

init();
