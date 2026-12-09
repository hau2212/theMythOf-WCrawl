/* WCrawl V_16.12 web UI: plain strict JS, no build step, no external requests.
 * Every value from the tested site reaches the page through textContent / value (never parsed as HTML).
 * Polling never touches #modalRoot / #paletteRoot and never re-renders #main while you type or select text there. */
'use strict';
(() => {
  const POLL_MS = 2000;
  const CRAWL = 'Tài khoản crawl';
  const METHODS = ['GET', 'POST', 'PUT', 'PATCH', 'DELETE'];
  const LIMIT = 1500;
  const S = {
    route: 'tong-quan', arg: null, sum: null, data: {}, raw: {}, tab: {}, q: '',
    detail: null, detailRaw: '', lost: false, expired: false, busy: new Set(), pending: false,
    sel: new Set(), mf: '', bf: '', respRole: CRAWL, pretty: true,
    comp: { key: '', role: CRAWL, text: '', res: null, sending: false },
    heldDrafts: {}, remember: false, open: new Set(), draft: null, draftBase: '',
    bugMeta: null, roleMeta: null, palApis: null, navKey: '',
    stageOpen: false, stageKey: '', stageParent: '', heldKey: '', lastChk: null,
    tempForm: { target: '', nodeType: 'button', label: '', confirm: true }
  };

  // ------------------------------------------------------------------------------------------ DOM helpers
  const $ = (s) => document.querySelector(s);
  function el(tag, a, ...kids) {
    const e = document.createElement(tag);
    let val;
    if (a) {
      for (const k of Object.keys(a)) {
        const v = a[k];
        if (v == null || v === false) continue;
        if (k === 'class') e.className = v;
        else if (k === 'text') e.textContent = String(v);
        else if (k === 'value') val = String(v);
        else if (k === 'checked') e.checked = true;
        else if (k.startsWith('on') && typeof v === 'function') e.addEventListener(k.slice(2), v);
        else e.setAttribute(k, v === true ? '' : String(v));
      }
    }
    for (const c of kids.flat(5)) {
      if (c == null || c === false) continue;
      e.append(c instanceof Node ? c : document.createTextNode(String(c)));
    }
    if (val !== undefined) e.value = val;
    return e;
  }
  const NS = 'http://www.w3.org/2000/svg';
  function icon(d, size) {
    const s = document.createElementNS(NS, 'svg');
    const z = String(size || 15);
    for (const [k, v] of [['width', z], ['height', z], ['viewBox', '0 0 24 24'], ['aria-hidden', 'true'], ['fill', 'none'],
      ['stroke', 'currentColor'], ['stroke-width', '1.8'], ['stroke-linecap', 'round'], ['stroke-linejoin', 'round']]) s.setAttribute(k, v);
    const p = document.createElementNS(NS, 'path');
    p.setAttribute('d', d);
    s.append(p);
    return s;
  }
  const n0 = (v) => (typeof v === 'number' && isFinite(v) ? v : 0);
  const fmt = (v) => n0(v).toLocaleString('vi-VN');
  const low = (x) => String(x == null ? '' : x).toLowerCase();
  const has = (q, ...xs) => !q || xs.some((x) => x != null && low(x).includes(q));
  const pct = (a, b) => (b ? Math.round(n0(a) * 100 / b) : 0);
  const uniq = (xs) => [...new Set(xs.filter((x) => x != null && x !== ''))];
  const statusTxt = (s) => (s == null || s === 0 ? '-' : String(s));
  function toneOf(st) {
    const n = Number(st) || 0;
    if (!n) return 'na';
    if (n < 300) return 'ok';
    if (n < 400) return 'no';
    if (n < 500) return 'wa';
    return 'ri';
  }
  function badge(b, extra) {
    return el('span', { class: 'badge t-' + (b && b.tone ? b.tone : 'na') + (extra ? ' ' + extra : ''),
      title: b && b.hint ? b.hint : null, text: b && b.label ? b.label : 'Chưa test' });
  }
  const tag = (label, tone, title) => el('span', { class: 'badge t-' + (tone || 'no'), title: title || null, text: label });
  const method = (m) => el('span', { class: 'm m-' + low(m), text: m || '' });
  const path = (p) => el('span', { class: 'p', title: p || null, text: p || '' });
  function time(ms) {
    if (!ms) return '';
    if (typeof ms !== 'number') return String(ms);
    const d = new Date(ms);
    const p2 = (x) => String(x).padStart(2, '0');
    return p2(d.getHours()) + ':' + p2(d.getMinutes()) + ' ' + p2(d.getDate()) + '/' + p2(d.getMonth() + 1);
  }
  function empty(title, text, action) {
    return el('div', { class: 'empty' }, el('b', { text: title }), text || null, action ? el('div', { class: 'btns' }, action) : null);
  }
  const page = (...kids) => el('div', { class: 'page' }, kids);
  function head(title, lead, actions) {
    return el('div', { class: 'head' },
      el('div', { class: 't' }, el('h1', { text: title }), lead ? el('div', { class: 'lead' }, lead) : null),
      actions && actions.filter(Boolean).length ? el('div', { class: 'btns' }, actions) : null);
  }
  function btn(label, fn, cls, key, attrs) {
    return el('button', Object.assign({ type: 'button', class: 'btn' + (cls ? ' ' + cls : ''), disabled: key ? S.busy.has(key) : false,
      'data-k': key ? 'b:' + key : null, onclick: fn }, attrs || {}), label);
  }
  function tabs(key, list, def, compact) {
    const cur = S.tab[key] || def || list[0][0];
    return el('div', { class: 'tabs' + (compact ? ' compact' : ''), role: 'tablist' }, list.map(([id, name, count]) =>
      el('button', { type: 'button', class: 'tab', role: 'tab', 'aria-selected': String(cur === id), 'data-k': 'tab:' + key + ':' + id,
        onclick: () => { S.tab[key] = id; render(); } }, name, count == null ? null : el('span', { class: 'c', text: fmt(count) }))));
  }
  const tabOf = (key, def) => S.tab[key] || def;
  function table(headCols, rows, opts = {}) {
    const sk = opts.sk || 't:' + S.route;
    if (!rows.length) {
      return el('div', { class: 'card tablewrap', 'data-sk': sk },
        opts.empty || empty('Không có dòng nào', S.q ? 'Không dòng nào khớp "' + S.q + '". Xóa ô lọc để xem tất cả.' : ''));
    }
    return el('div', { class: 'card tablewrap', 'data-sk': sk },
      el('table', null,
        el('thead', null, el('tr', null, headCols.map((h) => (h instanceof Node ? el('th', { class: 'w-chk' }, h)
          : el('th', { class: h.c || null, text: h.t != null ? h.t : h }))))),
        el('tbody', null, rows)),
      opts.foot ? el('div', { class: 'foot' }, opts.foot) : null);
  }
  function details(key, summary, ...kids) {
    const d = el('details', { 'data-ok': key, open: S.open.has(key) }, el('summary', { text: summary }), kids);
    d.addEventListener('toggle', () => { if (d.open) S.open.add(key); else S.open.delete(key); });
    return d;
  }
  function toast(text, bad) {
    const t = $('#toast');
    t.textContent = text;
    t.className = 'toast show' + (bad ? ' bad' : '');
    clearTimeout(toast.h);
    toast.h = setTimeout(() => { t.className = 'toast' + (bad ? ' bad' : ''); }, bad ? 5200 : 3200);
  }
  function copy(text) {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(text || '').then(() => toast('Đã chép vào clipboard'), () => toast('Trình duyệt không cho chép', true));
    } else toast('Trình duyệt không hỗ trợ chép', true);
  }

  // ------------------------------------------------------------------------------------------ form helpers
  const inp = (value, attrs) => el('input', Object.assign({ class: 'inp', type: 'text', value: value == null ? '' : String(value), spellcheck: 'false' }, attrs || {}));
  const ta = (value, attrs) => el('textarea', Object.assign({ class: 'ta', value: value == null ? '' : String(value), spellcheck: 'false' }, attrs || {}));
  const sel = (options, value, attrs) => el('select', Object.assign({ class: 'sel', value: value == null ? '' : String(value) }, attrs || {}),
    options.map(([k, l]) => el('option', { value: k, text: l })));
  function chk(label, checked, attrs) {
    const i = el('input', Object.assign({ type: 'checkbox', checked: !!checked }, attrs || {}));
    return { box: el('label', { class: 'check' }, i, el('span', { text: label })), input: i };
  }
  function field(label, control, hint) {
    return el('div', { class: 'field' }, el('span', { class: 'flabel', text: label }), control, hint ? el('span', { class: 'fhint', text: hint }) : null);
  }
  function onEnter(input, fn) {
    input.addEventListener('keydown', (e) => {
      if (e.key === 'Enter' && !e.shiftKey && e.target.tagName !== 'TEXTAREA') { e.preventDefault(); fn(); }
    });
  }
  const splitList = (s) => String(s || '').split(/[\n,]+/).map((x) => x.trim()).filter(Boolean);

  // ------------------------------------------------------------------------------------------ network
  async function get(what, q) {
    const r = await fetch('/api/' + what + (q ? '?' + new URLSearchParams(q) : ''), { credentials: 'same-origin', cache: 'no-store' });
    if (r.status === 401) { S.expired = true; throw new Error('Phiên đã hết. Mở lại WCrawl Web từ Burp.'); }
    const text = await r.text();
    if (!r.ok) throw new Error(safeError(text, r.status));
    return text;
  }
  async function post(what, body) {
    const r = await fetch('/api/' + what, { method: 'POST', credentials: 'same-origin', cache: 'no-store',
      headers: { 'Content-Type': 'application/json', 'X-WCrawl': '1' }, body: JSON.stringify(body || {}) });
    if (r.status === 401) { S.expired = true; throw new Error('Phiên đã hết. Mở lại WCrawl Web từ Burp.'); }
    const text = await r.text();
    if (!r.ok) throw new Error(safeError(text, r.status));
    return JSON.parse(text);
  }
  function safeError(text, code) {
    try { return JSON.parse(text).error || ('Lỗi ' + code); } catch (e) { return 'Lỗi ' + code; }
  }
  /** One-shot action from a button: busy-guard, toast the bridge note, refresh. */
  async function act(what, body, key) {
    if (key) {
      if (S.busy.has(key)) return null;
      S.busy.add(key);
      render();
    }
    let r = null;
    try {
      r = await post(what, body || {});
      if (r && r.note) toast(r.note, r.ok === false);
    } catch (e) { toast(e.message, true); }
    if (key) S.busy.delete(key);
    await refresh(true);
    if (key) render();
    return r;
  }
  /** Action from a modal form: errors stay in the form, success toasts and closes. */
  async function submit(what, body, setErr) {
    const r = await post(what, body);
    if (!r || r.ok === false) { setErr((r && r.note) || 'Không thực hiện được'); return false; }
    if (r.note) toast(r.note);
    refresh(true);
    return true;
  }

  // ------------------------------------------------------------------------------------------ modal layer
  let modalCloser = null;
  function openModal(o) {
    const root = $('#modalRoot');
    if (modalCloser) modalCloser();
    const prevFocus = document.activeElement;
    let closed = false;
    const close = () => {
      if (closed) return;
      closed = true;
      root.hidden = true;
      root.replaceChildren();
      modalCloser = null;
      if (o.onClose) o.onClose();
      if (prevFocus && prevFocus.focus && document.body.contains(prevFocus)) prevFocus.focus({ preventScroll: true });
      if (S.pending) paint();
    };
    const box = el('div', { class: 'modal' + (o.lg ? ' lg' : ''), role: 'dialog', 'aria-modal': 'true', 'aria-label': o.title },
      el('div', { class: 'modal-hd' }, el('h2', { text: o.title }),
        el('button', { type: 'button', class: 'iconbtn', 'aria-label': 'Đóng', title: 'Đóng (Esc)', onclick: close }, icon(I.x, 14))),
      el('div', { class: 'modal-bd' }, o.body),
      o.foot ? el('div', { class: 'modal-ft' }, o.foot) : null);
    root.replaceChildren(box);
    root.hidden = false;
    root.onmousedown = (e) => { if (e.target === root) close(); };
    modalCloser = close;
    const f = box.querySelector('.modal-bd input:not([type=checkbox]), .modal-bd textarea, .modal-bd select');
    if (f) f.focus();
    return close;
  }
  function modalForm(o) {
    const err = el('div', { class: 'ferr', role: 'alert' });
    let busy = false;
    const ok = el('button', { type: 'button', class: 'btn ' + (o.danger ? 'danger' : 'pri') }, o.okLabel || 'Lưu');
    const run = async () => {
      if (busy) return;
      busy = true;
      ok.disabled = true;
      err.textContent = '';
      let done = false;
      try { done = await o.onOk((m) => { err.textContent = m || ''; }); } catch (e) { err.textContent = e.message; }
      busy = false;
      ok.disabled = false;
      if (done) close();
    };
    ok.addEventListener('click', run);
    const close = openModal({ title: o.title, lg: o.lg, body: [o.body, err], onClose: o.onClose,
      foot: [o.extra || null, el('button', { type: 'button', class: 'btn', onclick: () => close() }, 'Hủy bỏ'), ok] });
    for (const i of o.enter || []) onEnter(i, run);
    return close;
  }
  function confirmBox(title, text, okLabel, danger, extraBody) {
    return new Promise((res) => {
      let answered = false;
      modalForm({ title, okLabel, danger, body: [el('p', { class: 'fg2', text }), extraBody || null],
        onOk: async () => { answered = true; res(true); return true; },
        onClose: () => { if (!answered) res(false); } });
    });
  }

  // ------------------------------------------------------------------------------------------ navigation
  const I = {
    home: 'M4 4h7v7H4zM13 4h7v4h-7zM13 10h7v10h-7zM4 13h7v7H4z',
    api: 'M8 6l-5 6 5 6M16 6l5 6-5 6',
    layers: 'M12 3l9 4.5-9 4.5-9-4.5zM3 12l9 4.5 9-4.5M3 16.5l9 4.5 9-4.5',
    branch: 'M6 3v12M18 9a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM6 21a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM18 9c0 5-12 2-12 6',
    shield: 'M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6z',
    bug: 'M12 8v5M12 16h.01M10.3 3.9L2.4 18a2 2 0 0 0 1.7 3h15.8a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0z',
    user: 'M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4 21a8 8 0 0 1 16 0',
    inbox: 'M4 13l3-8h10l3 8v6H4zM4 13h5l1 2h4l1-2h5',
    excel: 'M4 4h16v16H4zM4 10h16M4 15h16M10 4v16',
    server: 'M4 5h16v6H4zM4 13h16v6H4zM8 8h.01M8 16h.01',
    log: 'M6 3h9l4 4v14H6zM9 12h7M9 16h7',
    cog: 'M5 6h14M5 12h14M5 18h14M9 4v4M15 10v4M8 16v4',
    x: 'M6 6l12 12M18 6L6 18',
    search: 'M11 18a7 7 0 1 0 0-14 7 7 0 0 0 0 14zM20 20l-4-4'
  };
  const NODE_OPTS = [
    ['button', 'button (Nút bấm)'],
    ['link', 'link (Đường dẫn / Menu)'],
    ['tab', 'tab (Thẻ Tab)'],
    ['form', 'form (Biểu mẫu)'],
    ['modal', 'modal (Popup / Hộp thoại)'],
    ['icon', 'icon (Biểu tượng)'],
    ['folder', 'folder (Thư mục / Màn hình)']
  ];
  const nodeBadge = (nt) => el('span', { class: 'ntype nt-' + low(nt || 'folder'), text: nt || 'folder' });
  const PAGES = [
    ['', [['tong-quan', 'Tổng quan', I.home, null]]],
    ['Crawl', [['api', 'API', I.api, (s) => s.counts.apis],
      ['temp-path', 'Temp Path', I.layers, (s) => s.tempPathCount || null, true],
      ['nhanh', 'Nhánh', I.branch, (s) => s.counts.branches]]],
    ['Kiểm tra', [['phan-quyen', 'Phân quyền', I.shield, (s) => s.counts.risk + s.counts.bad || null],
      ['loi', 'Lỗi', I.bug, (s) => s.counts.bugs || null], ['vai-tro', 'Vai trò', I.user, (s) => s.counts.roles]]],
    ['Việc', [['cho-xu-ly', 'Chờ xử lý', I.inbox, (s) => s.counts.inbox || null, true]]],
    ['Dự án', [['excel', 'Excel', I.excel, null], ['server', 'Server', I.server, null]]],
    ['Hệ thống', [['nhat-ky', 'Nhật ký', I.log, null], ['cai-dat', 'Cài đặt', I.cog, null]]]
  ];
  const DATA = { 'tong-quan': null, api: 'apis', 'temp-path': 'apis', nhanh: 'branches', 'phan-quyen': 'matrix', loi: 'bugs', 'vai-tro': 'roles',
    'cho-xu-ly': 'inbox', excel: 'excel', server: 'server', 'nhat-ky': 'log', 'cai-dat': 'settings' };
  function pageInfo(id) {
    for (const [group, items] of PAGES) for (const it of items) if (it[0] === id) return { group, name: it[1] };
    return { group: '', name: 'Tổng quan' };
  }
  const openApi = (id) => { location.hash = '#/' + (S.route === 'temp-path' ? 'temp-path' : 'api') + '/' + id; };
  function openApiTab(id, tab) {
    S.tab.dt = tab || 'tong';
    openApi(id);
  }

  // ------------------------------------------------------------------------------------------ custom right-click menu
  function closeCtx() {
    const root = $('#ctxRoot');
    if (!root || root.hidden) return false;
    root.hidden = true;
    root.replaceChildren();
    return true;
  }
  let ctxRuleIdx = -1;
  function setCtxPos(x, y) {
    try {
      const sh = document.styleSheets && document.styleSheets[0];
      if (!sh) return;
      if (ctxRuleIdx >= 0 && ctxRuleIdx < sh.cssRules.length) sh.deleteRule(ctxRuleIdx);
      ctxRuleIdx = sh.insertRule('.ctx-menu{left:' + Math.round(x) + 'px;top:' + Math.round(y) + 'px}', sh.cssRules.length);
    } catch (e) { /* stylesheet unavailable */ }
  }
  function openCtx(ev, title, items) {
    ev.preventDefault();
    ev.stopPropagation();
    const root = $('#ctxRoot');
    if (!root) return;
    const rows = items.filter(Boolean);
    if (!rows.length) return;
    const menu = el('div', { class: 'ctx-menu', role: 'menu', 'aria-label': title || 'Menu thao tác nhanh' },
      title ? el('div', { class: 'ctx-hd', text: title }) : null,
      rows.map((it) => it === '-' ? el('div', { class: 'ctx-sep', role: 'separator' })
        : el('button', { type: 'button', class: 'ctx-item' + (it.danger ? ' danger' : ''), role: 'menuitem',
          onclick: () => { closeCtx(); it.run(); } },
        el('span', { class: 'trunc', text: it.label }),
        it.sub ? el('span', { class: 'ctx-sub', text: it.sub }) : null)));
    menu.addEventListener('keydown', (e) => {
      const btns = [...menu.querySelectorAll('.ctx-item')];
      const cur = btns.indexOf(document.activeElement);
      if (e.key === 'ArrowDown') { e.preventDefault(); btns[(cur + 1) % btns.length].focus(); }
      else if (e.key === 'ArrowUp') { e.preventDefault(); btns[(cur - 1 + btns.length) % btns.length].focus(); }
      else if (e.key === 'Escape') { e.preventDefault(); closeCtx(); }
    });
    setCtxPos(8, 8);
    root.replaceChildren(menu);
    root.hidden = false;
    root.onmousedown = (e) => { if (e.target === root) closeCtx(); };
    root.oncontextmenu = (e) => { e.preventDefault(); if (e.target === root) closeCtx(); };
    const r = menu.getBoundingClientRect();
    const x = Math.max(8, Math.min(ev.clientX, window.innerWidth - r.width - 8));
    const y = Math.max(8, Math.min(ev.clientY, window.innerHeight - r.height - 8));
    setCtxPos(x, y);
  }

  function drawNav() {
    const s = S.sum;
    const key = S.route + '|' + (s ? JSON.stringify(s.counts) + '|' + s.tempPathCount : '');
    if (key === S.navKey) return;
    S.navKey = key;
    $('#nav').replaceChildren(...PAGES.map(([group, items]) => el('div', null,
      group ? el('div', { class: 'nav-group', text: group }) : null,
      items.map(([id, name, ic, count, hot]) => {
        const c = s && count ? count(s) : null;
        return el('a', { class: 'nav-item', href: '#/' + id, 'aria-current': S.route === id ? 'page' : null },
          icon(ic), el('span', { class: 'grow trunc', text: name }),
          c ? el('span', { class: 'count' + (hot ? ' hot' : ''), text: fmt(c) }) : null);
      }))));
  }
  function setSwitch(sel_, on, title) {
    const b = $(sel_);
    if (!b) return;
    b.setAttribute('aria-checked', String(!!on));
    b.className = 'pill' + (on ? ' on' : '');
    b.title = title;
  }
  function drawQueue(s) {
    const q = s.queue || {};
    const bar = $('#queueBar');
    const total = n0(q.total);
    if (!total) { bar.hidden = true; return; }
    if (!bar.firstChild) {
      bar.append(el('span', { class: 'qtext' }), el('button', { type: 'button', class: 'btn xs', onclick: () => act('queue-cancel', {}, 'qcancel') }, 'Hủy gửi'));
    }
    bar.hidden = false;
    bar.firstChild.textContent = 'Đang gửi Test quyền: ' + fmt(q.inFlight) + ' đang chạy · ' + fmt(q.queued) + ' đang chờ'
      + (q.waitSec ? ' · còn khoảng ' + q.waitSec + ' giây' : '');
  }

  // ------------------------------------------------------------------------------------------ live intercept bar & modal
  function openHeldModal(h) {
    const cut = String(h.request || '').includes('[... cắt bớt sau');
    const initText = S.heldDrafts[h.id] != null ? S.heldDrafts[h.id] : (h.request || '');
    const ed = ta(initText, { class: 'code-ed', rows: '16', readonly: cut, 'aria-label': 'Sửa request đang dừng #' + h.id,
      oninput: (e) => { S.heldDrafts[h.id] = e.target.value; } });
    let close = null;
    const finish = async (what) => {
      S.heldDrafts[h.id] = ed.value;
      close();
      await heldDo(h, what);
    };
    close = openModal({
      title: 'Request đang dừng tại Proxy #' + h.id + ' · ' + h.method + ' ' + h.path,
      lg: true,
      body: [
        el('div', { class: 'btns' }, method(h.method), el('span', { class: 'mono', text: h.host + h.path }),
          h.branch ? tag('Nhánh: ' + h.branch, 'in') : null, h.timedOut ? tag('Hết giờ chờ trình duyệt', 'wa') : null),
        h.reason ? el('p', { class: 'fhint', text: 'Lý do dừng: ' + h.reason }) : null,
        field(cut ? 'Raw HTTP Request (quá dài, chỉ xem)' : 'Raw HTTP Request (sửa trực tiếp header / cookie / body trước khi cho qua)', ed),
        el('div', { class: 'btns' },
          btn('Định dạng JSON body', () => { const p = prettyHttp(ed.value, '\r\n\r\n'); if (p) { ed.value = p; S.heldDrafts[h.id] = p; } else toast('Body không phải JSON', true); }, 'xs'),
          btn('Khôi phục nguyên gốc', () => { ed.value = h.request || ''; delete S.heldDrafts[h.id]; }, 'xs'),
          btn('Chép Raw Request', () => copy(ed.value), 'xs'),
          h.host ? btn('Luôn trả 200 giả cho endpoint này', () => act('gate-quick-rule', { host: h.host, path: h.path, method: h.method, effect: 'FAKE_200' }), 'xs') : null)
      ],
      foot: [
        el('button', { type: 'button', class: 'btn danger', onclick: () => finish('cancel') }, 'Hủy (Drop)'),
        el('button', { type: 'button', class: 'btn', onclick: () => finish('later') }, 'Để sau (trả 200 giả)'),
        el('button', { type: 'button', class: 'btn sub', onclick: () => finish('pass-quiet') }, 'Cho qua (ẩn Logger++)'),
        el('button', { type: 'button', class: 'btn pri', onclick: () => finish('pass') }, 'Cho qua (gửi tới Server)')
      ]
    });
  }

  function drawHeldBar(s) {
    const bar = $('#heldBar');
    if (!bar) return;
    const heldCnt = n0(s.held);
    if (!heldCnt || S.route === 'cho-xu-ly') { bar.hidden = true; S.heldKey = ''; return; }
    const top = s.topHeld || [];
    const key = heldCnt + '|' + JSON.stringify(top.map((h) => [h.id, h.timedOut])) + '|' + [...S.busy].filter((k) => k.startsWith('held')).join(',');
    if (key === S.heldKey && !bar.hidden) return;
    S.heldKey = key;
    bar.hidden = false;
    bar.replaceChildren(
      el('div', { class: 'heldbar-hd' },
        el('span', null, el('b', { text: 'Đang dừng ' + fmt(heldCnt) + ' request tại Proxy' }), ' — trình duyệt đang chờ bạn thao tác trực tiếp trên từng request:'),
        el('div', { class: 'btns' },
          heldCnt > 1 ? btn('Cho qua tất cả', () => heldAll('pass', 'Cho qua tất cả'), 'xs sub', 'heldall') : null,
          heldCnt > 1 ? btn('Hủy tất cả', () => heldAll('cancel', 'Hủy tất cả'), 'xs danger', 'heldall') : null,
          el('a', { class: 'btn xs', href: '#/cho-xu-ly' }, 'Mở Chờ xử lý (' + fmt(heldCnt) + ')'))),
      ...top.map((h) => {
        const busy = S.busy.has('held:' + h.id);
        return el('div', { class: 'held-mini' },
          el('span', { class: 'mono mut num', text: '#' + h.id }),
          method(h.method),
          el('span', { class: 'mono mut', text: h.host }),
          path(h.path),
          h.branch ? el('span', { class: 'fhint trunc', text: '→ ' + h.branch }) : null,
          el('span', { class: 'grow' }),
          btn('Sửa & thao tác...', () => openHeldModal(h), 'xs sub', null, { disabled: busy }),
          btn('Cho qua', () => heldDo(h, 'pass'), 'xs pri', null, { disabled: busy }),
          btn('200 giả', () => heldDo(h, 'later'), 'xs', null, { disabled: busy, title: 'Giữ API trên cây, trả HTTP 200 giả cho trình duyệt (không chạm Server)' }),
          btn('Hủy', () => heldDo(h, 'cancel'), 'xs danger', null, { disabled: busy }));
      }));
  }

  // ------------------------------------------------------------------------------------------ pre-written UI elements (button "A")
  function openStageModal(defaultParent) {
    const s = S.sum || {};
    const par = inp(defaultParent != null ? defaultParent : (S.stageParent || s.branch || 'Toppage'),
      { list: 'dlStagePar', placeholder: 'Nhánh cha (để trống = nhánh gốc)' });
    const nt = sel(NODE_OPTS, 'button');
    const labels = ta('', { rows: '4', placeholder: 'Ví dụ:\nA\nB\nLưu đơn hàng\n(Mỗi dòng hoặc dấu phẩy là 1 nút. Ví dụ gõ A -> button "A")' });
    const arm = chk('Chờ bấm ngay nút đầu tiên (chưa hiện trên cây; khi bấm nút có API tới mới tự tạo nhánh)', true);
    const now = chk('Tạo sẵn nhánh trên cây ngay lập tức (không cần đợi API)', false);
    modalForm({
      title: 'Ghi sẵn nút / phần tử sắp bấm',
      okLabel: 'Ghi sẵn',
      body: [
        el('p', { class: 'note', text: 'Ghi trước các nút bạn sắp bấm trên giao diện web (vd: button "A"). Nút nằm ở thanh chờ và KHÔNG làm rác cây nhánh — chỉ khi bạn bấm nút đó trên web và có API đi vào thì nhánh mới xuất hiện cùng API!' }),
        el('div', { class: 'fgrid' }, field('Thuộc nhánh cha', par, 'Chọn nhánh cha hiện tại hoặc gõ tên nhánh'), field('Loại phần tử', nt)),
        branchDatalist('dlStagePar'),
        field('Tên nút / phần tử (nhập 1 hoặc nhiều nút)', labels, 'Tự format chuẩn: chọn button + gõ A → button "A".'),
        el('div', { class: 'field' }, arm.box, now.box)
      ],
      onOk: async (setErr) => {
        if (!labels.value.trim()) { setErr('Nhập ít nhất 1 tên nút (vd: A)'); return false; }
        S.stageParent = par.value.trim();
        S.stageOpen = true;
        return submit('stage-add', { parent: par.value.trim(), nodeType: nt.value, label: labels.value, arm: arm.input.checked, createNow: now.input.checked }, setErr);
      }
    });
  }

  function ensureStageDom(bar) {
    if (bar.firstChild) return;
    const typeSel = sel(NODE_OPTS, 'button', { class: 'sel sm', id: 'stageTypeSel', 'aria-label': 'Loại phần tử ghi sẵn' });
    const nameIn = inp('', { class: 'inp sm stage-in', id: 'stageNameIn', placeholder: 'Ghi trước tên nút (vd: A hoặc A, B, Lưu)...' });
    const quickAdd = async (armNow) => {
      const v = nameIn.value.trim();
      if (!v) { nameIn.focus(); toast('Nhập tên nút sắp bấm trước (vd: A)', true); return; }
      const par = S.stageParent || (S.sum && S.sum.branch) || 'Toppage';
      const r = await act('stage-add', { parent: par, nodeType: typeSel.value, label: v, arm: armNow }, 'stadd');
      if (r && r.ok !== false) nameIn.value = '';
    };
    onEnter(nameIn, () => quickAdd(true));
    bar.append(
      el('div', { class: 'stage-top' },
        el('span', { class: 'stage-title' }, 'Nút sắp bấm dưới ', el('b', { id: 'stageParLabel' }), ':'),
        typeSel,
        nameIn,
        el('button', { type: 'button', class: 'btn xs pri', onclick: () => quickAdd(true) }, '+ Ghi & Chờ bấm'),
        el('button', { type: 'button', class: 'btn xs', onclick: () => quickAdd(false) }, '+ Ghi hàng chờ'),
        el('button', { type: 'button', class: 'btn xs', onclick: () => openStageModal() }, 'Nhiều nút / Đổi cha...'),
        el('button', { type: 'button', class: 'btn xs', id: 'stageClearHitBtn', hidden: true, onclick: () => act('stage-delete', { clearHit: true }, 'stclr') }, 'Dọn nút đã hiện'),
        el('button', { type: 'button', class: 'btn xs', onclick: () => { S.stageOpen = false; drawChrome(); } }, 'Ẩn thanh')),
      el('div', { class: 'stage-chips', id: 'stageChips' }));
  }

  function drawStageBar(s) {
    const bar = $('#stageBar');
    if (!bar) return;
    const list = s.staged || [];
    const show = S.stageOpen || list.length > 0;
    if (!show) { bar.hidden = true; S.stageKey = ''; return; }
    bar.hidden = false;
    ensureStageDom(bar);
    const par = S.stageParent || s.branch || 'Toppage';
    $('#stageParLabel').textContent = par;
    const clrBtn = $('#stageClearHitBtn');
    if (clrBtn) clrBtn.hidden = !list.some((x) => x.hits > 0);
    const key = JSON.stringify(list) + '|' + par;
    if (key === S.stageKey) return;
    S.stageKey = key;
    const chips = $('#stageChips');
    if (!list.length) {
      chips.replaceChildren(el('span', { class: 'fhint', text: 'Chưa có nút nào trong hàng chờ. Gõ "A" rồi bấm "+ Ghi & Chờ bấm": khi bạn bấm nút A trên web và có API gọi đi, nhánh button "A" mới tự xuất hiện!' }));
      return;
    }
    chips.replaceChildren(...list.map((st) => {
      const stateTxt = st.armed ? 'Đang chờ bấm...' : (st.hits > 0 ? 'Đã hiện (' + fmt(st.hits) + ' API)' : 'Bấm để chờ');
      return el('button', {
        type: 'button',
        class: 'stage-chip' + (st.armed ? ' armed' : (st.hits > 0 ? ' hit' : '')),
        title: st.fullPath + ' — Bấm để ' + (st.armed ? 'tắt chờ bấm' : 'chờ bấm nút này') + ' · Chuột phải để thêm tuỳ chọn',
        onclick: () => act('stage-arm', { id: st.armed ? '' : st.id }, 'starm:' + st.id),
        oncontextmenu: (ev) => stageCtx(ev, st)
      },
      nodeBadge(st.nodeType),
      el('span', { class: 'trunc', text: st.label }),
      el('span', { class: 'fhint num', text: '· ' + stateTxt }),
      st.hits > 0 ? el('span', { class: 'badge t-ok', title: 'Xem các API đã bắt vào ' + st.fullPath,
        onclick: (e) => { e.stopPropagation(); S.bf = st.fullPath; S.tab.api = 'all'; location.hash = '#/api'; }, text: 'Xem' }) : null,
      el('span', { class: 'stage-x', title: 'Xóa khỏi hàng chờ',
        onclick: (e) => { e.stopPropagation(); act('stage-delete', { id: st.id }, 'stdel:' + st.id); }, text: '×' }));
    }));
  }

  function captureDestLabel(s) {
    if (!s) return '';
    const armed = (s.staged || []).find((x) => x.armed);
    if (armed) return armed.fullPath + ' (đang chờ bấm)';
    if (s.tempPathMode) return (s.tempPathName || 'Temp Path') + ' (chế độ Temp Path)';
    return s.branch || '';
  }

  function drawChrome() {
    const s = S.sum;
    const info = pageInfo(S.route);
    $('#crumb').replaceChildren(...(info.group ? [el('span', { text: info.group }), el('span', { class: 'sep', text: '/' })] : []), el('b', { text: info.name }));
    document.title = info.name + ' - WCrawl';
    const banner = $('#banner');
    if (S.expired) {
      banner.hidden = false;
      banner.textContent = 'Phiên đã hết hoặc Burp đã nạp lại extension. Trong Burp bấm nút "Web" để mở lại trang này.';
    } else if (S.lost) {
      banner.hidden = false;
      banner.textContent = 'Mất kết nối với Burp. Đang thử lại, dữ liệu dưới đây có thể đã cũ.';
    } else banner.hidden = true;
    $('#linkDot').className = 'dot ' + (S.lost || S.expired ? 'off' : 'on');
    $('#linkText').textContent = S.lost || S.expired ? 'Mất kết nối Burp' : 'Đã kết nối Burp';
    drawNav();
    if (!s) return;
    $('#brandVer').textContent = s.version;
    $('#brandSub').textContent = 'Workspace: ' + (s.workspace || '-');
    const dest = captureDestLabel(s);
    setSwitch('#capBtn', s.capture, s.capture ? 'Đang ghi API mới vào: ' + dest : 'Ghi API đang tắt: API mới không được ghi');
    setSwitch('#autoBtn', s.autoSend, s.autoSend ? 'Tự gửi Test quyền ngay khi ghi API' : 'Tự gửi đang tắt: chỉ ghi API');
    setSwitch('#tempBtn', s.tempPathMode, s.tempPathMode
      ? 'Đang bật Temp Path: mọi API mới chảy vào Temp Path để bạn lựa bỏ vào Path mong muốn (Chuột phải mở trang Temp Path)'
      : 'Bật để hứng API mới vào vùng trống Temp Path (không ảnh hưởng nhánh hiện tại)');
    const tc = $('#tempCnt');
    if (tc) { tc.hidden = !s.tempPathCount; tc.textContent = fmt(s.tempPathCount); }
    const staged = s.staged || [];
    const armed = staged.find((x) => x.armed);
    $('#stageDot').className = 'dot-sm ' + (armed ? 'on' : (staged.length ? 'warn' : ''));
    $('#stageBtn').className = 'pill' + (armed || S.stageOpen ? ' on' : '');
    $('#stageBtnText').textContent = armed ? ('Chờ: ' + armed.label) : (staged.length ? ('Nút chờ (' + fmt(staged.length) + ')') : '+ Ghi sẵn nút');
    const g = s.gate || {};
    $('#gateDot').className = 'dot-sm ' + (g.on ? 'warn' : '');
    $('#gateBtn').className = 'pill' + (g.on ? ' on' : '');
    $('#gateBtn').title = (g.sentence || 'Cổng chặn Proxy') + ' (Chuột phải để bật/tắt nhanh)';
    $('#heldText').textContent = fmt(s.held);
    $('#heldPill').className = 'pill num' + (s.held ? ' alert' : '');
    $('#branchText').textContent = s.branch;
    $('#branchBtn').title = 'Nhánh hiện tại: ' + s.branch + ' (Đích thực tế: ' + dest + '). Bấm để đổi nhánh, chuột phải để thêm nút.';
    $('#accText').textContent = s.account;
    drawHeldBar(s);
    drawStageBar(s);
    drawQueue(s);
  }

  // ------------------------------------------------------------------------------------------ shared pickers
  function branchOptions(includeAll) {
    const list = (S.sum && S.sum.branchesList) || [];
    return (includeAll ? [['', 'Tất cả nhánh']] : []).concat(list.map((b) => [b, b]));
  }
  function branchDatalist(id) {
    return el('datalist', { id }, ((S.sum && S.sum.branchesList) || []).map((b) => el('option', { value: b })));
  }
  function openCreateBranch(prefill) {
    const name = inp(typeof prefill === 'string' ? prefill : '', { placeholder: 'Ví dụ: Đơn hàng > Chi tiết', list: 'dlNewBranch' });
    const nt = sel([['folder', 'folder (Thư mục / Màn hình)']].concat(NODE_OPTS.filter((x) => x[0] !== 'folder')), 'folder');
    const pick = chk('Ghi API vào nhánh này ngay sau khi tạo', true);
    modalForm({ title: 'Tạo nhánh mới', okLabel: 'Tạo nhánh', enter: [name],
      body: [field('Tên nhánh', name, 'Dùng " > " để tạo nhánh con. Chọn tên đã có để nối tiếp nhánh cha.'), branchDatalist('dlNewBranch'),
        field('Loại Node', nt), el('div', { class: 'field' }, pick.box)],
      onOk: async (setErr) => {
        const clean = name.value.trim();
        if (!clean) { setErr('Nhập tên nhánh'); return false; }
        const ok = await submit('branch-create', { name: clean, select: pick.input.checked }, setErr);
        if (ok && nt.value !== 'folder') await post('branch-node-type', { path: clean, nodeType: nt.value });
        return ok;
      } });
  }
  function openBranchPicker() {
    const s = S.sum || {};
    const filter = inp('', { placeholder: 'Lọc nhánh...', 'aria-label': 'Lọc nhánh' });
    const list = el('div', { class: 'list pal-list' });
    let close = null;
    const draw = () => {
      const q = low(filter.value.trim());
      const items = (s.branchesList || []).filter((b) => has(q, b));
      list.replaceChildren(...(items.length ? items.map((b) => el('button', { type: 'button', class: 'pal-item' + (b === s.branch ? ' act' : ''),
        onclick: async () => { close(); await act('branch-select', { name: b }); } },
      el('span', { class: 'trunc', text: b }), b === s.branch ? el('span', { class: 'sub', text: 'Đang ghi' }) : null))
        : [el('div', { class: 'empty', text: 'Không có nhánh khớp. Bấm "Tạo nhánh" để tạo mới với tên này.' })]));
    };
    filter.addEventListener('input', draw);
    draw();
    const create = () => { const v = filter.value.trim(); close(); if (v) act('branch-create', { name: v, select: true }); else openCreateBranch(); };
    onEnter(filter, create);
    close = openModal({ title: 'Nhánh đang ghi API', body: [field('Chọn nhánh hoặc gõ tên mới', filter, 'Enter để tạo & chọn nhánh mang tên vừa gõ.'), list],
      foot: [el('button', { type: 'button', class: 'btn', onclick: () => close() }, 'Đóng'), el('button', { type: 'button', class: 'btn pri', onclick: create }, '+ Tạo nhánh')] });
  }
  function openAccount() {
    const s = S.sum || {};
    let close = null;
    const opt = (label, value, sub) => el('button', { type: 'button', class: 'pal-item' + ((s.accountRaw || '') === value ? ' act' : ''),
      onclick: async () => { close(); await act('crawl-account', { role: value }); } }, el('span', { class: 'trunc', text: label }), sub ? el('span', { class: 'sub', text: sub }) : null);
    close = openModal({ title: 'Tài khoản crawl', body: [
      el('p', { class: 'note', text: 'Request bạn duyệt web qua Burp được coi là của tài khoản này. Dùng để so sánh với các vai trò khi Test quyền.' }),
      el('div', { class: 'list pal-list' }, opt('Tự nhận diện', '', 'WCrawl đoán theo header / cookie'), (s.rolesList || []).map((r) => opt(r, r)))] });
  }
  function openGate() {
    const g = (S.sum && S.sum.gate) || {};
    const on = chk('Bật Cổng chặn / Dừng request tại Proxy', g.on);
    const scope = sel([['ALL_HOSTS', 'Mọi host'], ['HOST', 'Chỉ 1 host'], ['HOST_PATH', '1 host + path'], ['BRANCH', 'Chỉ khi đang crawl ở 1 nhánh']], g.scope || 'ALL_HOSTS');
    const host = inp(g.host, { placeholder: 'api.example.vn' });
    const pth = inp(g.path, { placeholder: '/api/orders/*' });
    const br = sel(branchOptions(false), g.branch || (S.sum && S.sum.branch) || '');
    const ms = METHODS.concat(['HEAD', 'OPTIONS']).map((m) => [m, chk(m, (g.methods || []).includes(m))]);
    const eff = sel([['ASK', 'Dừng lại & hỏi tôi trên Web (sửa / cho qua / 200 giả / hủy)'],
      ['FAKE_200', 'Giữ lại trên cây, trả 200 giả cho trình duyệt (không chạm Server)'],
      ['DROP', 'Chặn hẳn (cắt kết nối)']], g.effect || 'ASK');
    const fHost = field('Host', host, 'Ví dụ api.example.vn');
    const fPath = field('Path', pth, 'Dùng * cho mọi path con');
    const fBr = field('Nhánh', br);
    const sync = () => {
      const v = scope.value;
      fHost.hidden = !(v === 'HOST' || v === 'HOST_PATH');
      fPath.hidden = v !== 'HOST_PATH';
      fBr.hidden = v !== 'BRANCH';
    };
    const preset = (methodsList, effectVal) => {
      on.input.checked = true;
      scope.value = 'ALL_HOSTS';
      eff.value = effectVal;
      for (const [m, c] of ms) c.input.checked = methodsList.includes(m);
      sync();
    };
    scope.addEventListener('change', sync);
    sync();
    modalForm({ title: 'Cổng chặn & Dừng request trên Web', okLabel: 'Lưu cổng chặn', enter: [host, pth],
      body: [
        el('p', { class: 'note', text: g.sentence || 'Khi bật chế độ "Dừng lại & hỏi", mỗi request khớp điều kiện sẽ dừng ngay trên thanh vàng phía trên WCrawl Web để bạn sửa Raw Request, Cho qua, Trả 200 giả hoặc Hủy.' }),
        el('div', { class: 'btns' },
          btn('Mẫu: Dừng hỏi POST/PUT/PATCH/DELETE', () => preset(['POST', 'PUT', 'PATCH', 'DELETE'], 'ASK'), 'xs sub'),
          btn('Mẫu: Dừng hỏi MỌI request (kể cả GET)', () => preset(METHODS, 'ASK'), 'xs'),
          btn('Mẫu: Trả 200 giả cho POST/PUT/DELETE', () => preset(['POST', 'PUT', 'PATCH', 'DELETE'], 'FAKE_200'), 'xs')),
        el('div', { class: 'field' }, on.box),
        el('div', { class: 'fgrid' }, field('Chặn request nào?', scope), fHost, fPath, fBr),
        el('div', { class: 'field' }, el('span', { class: 'flabel', text: 'Method nào? (bỏ trống = mọi method)' }), el('div', { class: 'btns' }, ms.map(([, c]) => c.box))),
        field('Làm gì với request bị chặn?', eff)],
      onOk: (setErr) => submit('gate-save', { on: on.input.checked, scope: scope.value, host: host.value.trim(), path: pth.value.trim(), branch: br.value,
        methods: ms.filter(([, c]) => c.input.checked).map(([m]) => m), effect: eff.value }, setErr) });
  }

  function formatLeafPreview(nt, lbl) {
    const clean = String(lbl || '').trim().replace(/>/g, '-');
    if (!clean) return '';
    if (/^(button|btn|link|tab|form|modal|popup|icon|menu|dropdown)\s+".*"$/i.test(clean)) return clean;
    if (!nt || nt === 'folder' || nt === 'page') return clean;
    return nt + ' "' + clean.replace(/^"|"$/g, '').replace(/"/g, "'") + '"';
  }

  function openAssignModal(ids) {
    const s = S.sum || {};
    const tempName = s.tempPathName || 'Temp Path';
    const branches = (s.branchesList || []).filter((b) => b !== tempName);
    const initTarget = (s.branch && s.branch !== tempName) ? s.branch : (branches[0] || 'Toppage');
    const target = inp(initTarget, { list: 'dlMove', placeholder: 'Nhánh đích hoặc nhánh cha (vd: Đơn hàng)' });
    const nt = sel([['', 'Giữ nguyên nhánh đích (không nối nút con)']].concat(NODE_OPTS), '');
    const lbl = inp('', { placeholder: 'Tên nút / nhánh con mới (vd: A → button "A")' });
    const cfm = chk('Xác nhận vị trí cho các API này luôn', true);
    const fLbl = field('Tên nút / nhánh con', lbl, 'Ví dụ chọn button + gõ A → sẽ nối thành "... > button \\"A\\""');
    const prev = el('div', { class: 'fhint mono' });
    const sync = () => {
      fLbl.hidden = !nt.value;
      const base = target.value.trim();
      const leaf = nt.value ? formatLeafPreview(nt.value, lbl.value) : '';
      const dest = leaf ? (base ? base + ' > ' + leaf : leaf) : base;
      prev.textContent = dest ? ('Đích thực tế: ' + dest) : '';
    };
    nt.addEventListener('change', sync);
    target.addEventListener('input', sync);
    lbl.addEventListener('input', sync);
    sync();
    modalForm({
      title: 'Bỏ ' + fmt(ids.length) + ' API vào Path / Button',
      okLabel: 'Bỏ vào Path',
      enter: [target, lbl],
      body: [
        branches.length ? el('div', { class: 'quick-paths' },
          el('span', { class: 'fhint', text: 'Chọn nhanh:' }),
          branches.slice(0, 12).map((b) => btn(b, () => { target.value = b; sync(); }, 'xs'))) : null,
        field('Nhánh đích (hoặc nhánh cha)', target, 'Chọn nhánh có sẵn hoặc gõ đường dẫn mới (dùng " > " để phân cấp).'),
        branchDatalist('dlMove'),
        el('div', { class: 'fgrid' }, field('Gắn thêm nút / nhánh con? (tuỳ chọn)', nt), fLbl),
        prev,
        el('div', { class: 'field' }, cfm.box)
      ],
      onOk: async (setErr) => {
        if (!target.value.trim() && !lbl.value.trim()) { setErr('Chọn nhánh đích hoặc nhập tên nút'); return false; }
        if (nt.value && !lbl.value.trim()) { setErr('Nhập tên nút / nhánh con (hoặc chọn "Giữ nguyên nhánh đích")'); return false; }
        const ok = await submit('temp-assign', {
          ids,
          target: target.value.trim(),
          nodeType: nt.value,
          label: nt.value ? lbl.value.trim() : '',
          confirm: cfm.input.checked
        }, setErr);
        if (ok) S.sel.clear();
        return ok;
      }
    });
  }
  const openMove = (ids) => openAssignModal(ids);

  function openReplayRoleModal(ids) {
    const roles = ((S.sum && S.sum.rolesList) || []).concat([CRAWL]);
    if (!roles.length) { toast('Chưa có vai trò nào', true); return; }
    let close = null;
    close = openModal({
      title: 'Chọn vai trò gửi Test (' + fmt(ids.length) + ' API)',
      body: [el('div', { class: 'list pal-list' }, roles.map((r) => el('button', {
        type: 'button', class: 'pal-item',
        onclick: () => { close(); apiOp('replay', ids, { roles: [r] }); }
      }, el('span', { class: 'trunc', text: r }), r === CRAWL ? el('span', { class: 'sub', text: 'Bản gốc lúc crawl' }) : null)))]
    });
  }

  function shQuote(s) { return "'" + String(s || '').replace(/'/g, "'\\''") + "'"; }
  async function copyApiCurl(id) {
    try {
      const d = (S.detail && S.detail.id === id) ? S.detail : JSON.parse(await get('api', { id }));
      const [headPart, bodyPart] = splitHttp(d.request || '');
      const lines = headPart.split(/\r?\n/);
      const rl = (lines[0] || '').split(/\s+/);
      const m = rl[0] || d.method || 'GET';
      const url = d.url || ((d.secure ? 'https' : 'http') + '://' + d.host + d.path);
      const parts = ['curl -i -s -k -X ' + m + ' ' + shQuote(url)];
      for (let i = 1; i < lines.length; i++) {
        const l = lines[i];
        const c = l.indexOf(':');
        if (c <= 0) continue;
        const hn = l.slice(0, c).trim();
        if (/^(host|content-length|connection)$/i.test(hn)) continue;
        parts.push('  -H ' + shQuote(hn + ': ' + l.slice(c + 1).trim()));
      }
      if (bodyPart) parts.push('  --data-raw ' + shQuote(bodyPart));
      copy(parts.join(' \\\n'));
    } catch (e) { toast(e.message, true); }
  }

  function openNodeTypeModal(b) {
    const all = ((S.sum && S.sum.nodeTypes) || []).map((x) => [x.id, x.id + ' — ' + x.label]);
    const opts = all.length ? all : NODE_OPTS;
    const nt = sel(opts, b.nodeType || 'folder');
    modalForm({
      title: 'Đổi loại Node: ' + b.name,
      okLabel: 'Lưu loại Node',
      body: [field('Loại Node hiển thị trên cây & bảng', nt)],
      onOk: (setErr) => submit('branch-node-type', { path: b.name, nodeType: nt.value }, setErr)
    });
  }

  async function replayBranch(prefix) {
    try {
      const rows = S.data.api || JSON.parse(await get('apis'));
      const ids = rows.filter((r) => !r.hidden && inBranch(r.branch, prefix)).map((r) => r.id);
      if (!ids.length) { toast('Nhánh này chưa có API nào để Test quyền', true); return; }
      await apiOp('replay', ids);
    } catch (e) { toast(e.message, true); }
  }

  function apiCtx(ev, r) {
    const multi = S.sel.has(r.id) && S.sel.size > 1;
    const ids = multi ? [...S.sel] : [r.id];
    const tempName = (S.sum && S.sum.tempPathName) || 'Temp Path';
    const title = multi ? ('Đang chọn ' + fmt(ids.length) + ' API') : ('#' + r.id + ' · ' + r.method + ' ' + r.path);
    openCtx(ev, title, [
      !multi ? { label: 'Mở chi tiết API', sub: 'Enter', run: () => openApi(r.id) } : null,
      !multi ? { label: 'Sửa Request & gửi thử ngay', run: () => openApiTab(r.id, 'sua') } : null,
      { label: 'Test quyền ngay (mọi vai trò bật)', sub: fmt(ids.length) + ' API', run: () => apiOp('replay', ids) },
      { label: 'Test riêng 1 vai trò...', run: () => openReplayRoleModal(ids) },
      { label: 'Bật / tắt vai trò riêng cho API này...', run: () => openRoleScopeModal('API', ids) },
      '-',
      { label: 'Lựa bỏ vào Path / Button...', run: () => openAssignModal(ids) },
      r.branch !== tempName ? { label: 'Đưa về Temp Path', run: () => act('temp-assign', { ids, target: tempName, confirm: false }, 'tomv') } : null,
      (r.isNew || multi) ? { label: 'Xác nhận vị trí', run: () => apiOp('confirm', ids) } : null,
      r.dup ? { label: 'Giữ bản trùng', run: () => apiOp('keep-dup', ids) } : null,
      '-',
      r.host ? { label: 'Dừng & hỏi khi gặp endpoint này', sub: 'Proxy', run: () => act('gate-quick-rule', { host: r.host, path: r.path, method: r.method, effect: 'ASK' }) } : null,
      r.host ? { label: 'Giữ + trả 200 giả cho endpoint này', sub: '200 giả', run: () => act('gate-quick-rule', { host: r.host, path: r.path, method: r.method, effect: 'FAKE_200' }) } : null,
      r.host ? { label: 'Chặn hẳn (Drop) endpoint này', run: () => act('gate-quick-rule', { host: r.host, path: r.path, method: r.method, effect: 'DROP' }) } : null,
      '-',
      !multi ? { label: 'Ghi lỗi (IDOR / Phân quyền)...', run: () => openBug(r.id, null) } : null,
      { label: 'Đẩy sang Burp Repeater', run: () => apiOp('repeater', ids) },
      !multi ? { label: 'Chép cURL đầy đủ (kèm token / cookie)', run: () => copyApiCurl(r.id) } : null,
      !multi ? { label: 'Chép Method + Path', run: () => copy(r.method + ' ' + r.path) } : null,
      '-',
      r.hidden ? { label: 'Hiện lại API', run: () => apiOp('show', ids) } : { label: 'Ẩn API', run: () => apiOp('hide', ids) },
      { label: 'Xóa API...', danger: true, run: () => apiDelete(ids) }
    ]);
  }

  function branchCtx(ev, b) {
    const picked = [...S.sel];
    openCtx(ev, 'Nhánh: ' + b.name, [
      !b.active ? { label: 'Ghi API mới vào nhánh này', run: () => act('branch-select', { name: b.name }) } : null,
      { label: 'Ghi sẵn nút sắp bấm dưới nhánh này (vd: button "A")...', run: () => openStageModal(b.name) },
      { label: 'Tạo nhánh con dưới nhánh này...', run: () => openCreateBranch(b.name + ' > ') },
      { label: 'Đổi loại Node (button / link / form / tab...)...', sub: b.nodeType || 'folder', run: () => openNodeTypeModal(b) },
      picked.length ? { label: 'Bỏ ' + fmt(picked.length) + ' API đang chọn vào nhánh này', run: () => act('temp-assign', { ids: picked, target: b.name, confirm: true }) } : null,
      '-',
      { label: 'Xem danh sách API trong nhánh', sub: fmt(b.totalApis), run: () => { S.bf = b.name; S.tab.api = 'all'; location.hash = '#/api'; } },
      { label: 'Test quyền mọi API trong nhánh', run: () => replayBranch(b.name) },
      { label: 'Bật / tắt vai trò cho nhánh này...', run: () => openRoleScopeModal('BRANCH', [b.name]) },
      '-',
      { label: 'Đổi tên / Gộp nhánh...', run: () => openRename(b) },
      !(b.depth === 0 && b.name === 'Toppage') ? { label: 'Xóa nhánh...', danger: true, run: () => deleteBranch(b) } : null
    ]);
  }

  function stageCtx(ev, st) {
    openCtx(ev, 'Nút ghi sẵn: ' + st.fullPath, [
      { label: st.armed ? 'Tắt chờ bấm nút này' : 'Chờ bấm nút này (API kế tiếp sẽ tạo nhánh)', run: () => act('stage-arm', { id: st.armed ? '' : st.id }) },
      !st.onTree ? { label: 'Tạo luôn trên cây (không đợi API)', run: () => act('stage-materialize', { id: st.id }) } : null,
      st.onTree || st.hits > 0 ? { label: 'Xem API trong nhánh này', sub: fmt(st.hits), run: () => { S.bf = st.fullPath; S.tab.api = 'all'; location.hash = '#/api'; } } : null,
      { label: 'Thêm nút khác cùng nhánh cha...', run: () => openStageModal(st.parent) },
      '-',
      { label: 'Xóa khỏi hàng chờ', danger: true, run: () => act('stage-delete', { id: st.id }) },
      { label: 'Dọn tất cả nút đã xuất hiện', run: () => act('stage-delete', { clearHit: true }) }
    ]);
  }

  function gateCtx(ev) {
    const g = (S.sum && S.sum.gate) || {};
    openCtx(ev, 'Cổng chặn & Dừng request nhanh', [
      { label: 'Dừng & hỏi mọi POST / PUT / PATCH / DELETE', sub: 'Sửa trực tiếp', run: () => act('gate-save', { on: true, scope: 'ALL_HOSTS', host: '', path: '', branch: '', methods: ['POST', 'PUT', 'PATCH', 'DELETE'], effect: 'ASK' }) },
      { label: 'Dừng & hỏi MỌI request (kể cả GET)', run: () => act('gate-save', { on: true, scope: 'ALL_HOSTS', host: '', path: '', branch: '', methods: [], effect: 'ASK' }) },
      { label: 'Để sau (trả 200 giả) (POST/PUT/DELETE)', sub: 'Không chạm Server', run: () => act('gate-save', { on: true, scope: 'ALL_HOSTS', host: '', path: '', branch: '', methods: ['POST', 'PUT', 'PATCH', 'DELETE'], effect: 'FAKE_200' }) },
      g.on ? { label: 'Tắt Cổng chặn Proxy', danger: true, run: () => act('gate-toggle', { on: false }) } : null,
      '-',
      { label: 'Cấu hình Cổng chặn chi tiết...', run: openGate }
    ]);
  }

  async function apiOp(op, ids, extra) {
    const r = await act('api-act', Object.assign({ op, ids }, extra || {}), 'api:' + op);
    if (r && r.ok && ['hide', 'show', 'confirm', 'keep-dup'].includes(op)) S.sel.clear();
    return r;
  }
  async function apiDelete(ids) {
    const ok = await confirmBox('Xóa ' + ids.length + ' API?', 'API, kết quả Test quyền và lỗi đã ghi trên các API này sẽ bị xóa khỏi workspace. Không hoàn tác được.', 'Xóa API', true);
    if (!ok) return;
    const r = await act('api-act', { op: 'delete', ids }, 'api:delete');
    if (r && r.ok) {
      S.sel.clear();
      if (S.arg && ids.includes(Number(S.arg))) location.hash = '#/' + S.route;
    }
  }
  async function bugMeta() {
    if (S.bugMeta) return S.bugMeta;
    const d = S.data.loi && S.data.loi.types ? S.data.loi : JSON.parse(await get('bugs'));
    S.bugMeta = { types: d.types, severities: d.severities, statuses: d.statuses };
    return S.bugMeta;
  }
  async function roleMeta() {
    if (S.roleMeta) return S.roleMeta;
    const d = S.data['vai-tro'] && S.data['vai-tro'].tiers ? S.data['vai-tro'] : JSON.parse(await get('roles'));
    S.roleMeta = { tiers: d.tiers, modes: d.modes };
    return S.roleMeta;
  }
  async function openBug(apiId, b) {
    let m;
    let rows = null;
    try {
      m = await bugMeta();
      if (apiId == null) rows = (S.data.api || JSON.parse(await get('apis'))).filter((r) => !r.hidden);
    } catch (e) { toast(e.message, true); return; }
    if (rows && !rows.length) { toast('Chưa có API nào để ghi lỗi', true); return; }
    const apiSel = rows ? sel(rows.slice(0, LIMIT).map((r) => [String(r.id), '#' + r.id + '  ' + r.method + ' ' + r.path]), String(rows[0].id)) : null;
    const type = sel(m.types.map((t) => [t.key, t.label + ' (' + t.code + ')']), b ? b.typeKey : m.types[0].key);
    const sev = sel(m.severities.map((x) => [x.key, x.label]), b ? b.sevName : 'HIGH');
    const st = sel(m.statuses.map((x) => [x.key, x.label]), b ? b.statusKey : 'SUSPECT');
    const roleIn = inp(b ? b.role : '', { list: 'dlBugRoles', placeholder: 'Vai trò gọi được API (tuỳ chọn)' });
    const note = ta(b ? b.note : '', { placeholder: 'Ví dụ: Người dùng thường xem được đơn hàng của người khác khi đổi id.' });
    const explain = el('div', { class: 'fhint' });
    const syncExplain = () => { const t = m.types.find((x) => x.key === type.value); explain.textContent = t ? t.explain : ''; };
    type.addEventListener('change', syncExplain);
    syncExplain();
    modalForm({ title: b ? 'Sửa lỗi' : 'Ghi lỗi mới', okLabel: b ? 'Lưu thay đổi' : 'Ghi lỗi', lg: true,
      body: [apiSel ? field('API', apiSel) : null,
        el('div', { class: 'fgrid' }, el('div', { class: 'field' }, el('span', { class: 'flabel', text: 'Loại lỗi' }), type, explain), field('Mức độ', sev), field('Trạng thái', st)),
        el('div', { class: 'field' }, el('span', { class: 'flabel', text: 'Vai trò liên quan' }), roleIn,
          el('datalist', { id: 'dlBugRoles' }, ((S.sum && S.sum.rolesList) || []).map((r) => el('option', { value: r })))),
        field('Ghi chú', note)],
      onOk: (setErr) => submit('bug-save', { id: apiSel ? Number(apiSel.value) : apiId, bugId: b ? b.bugId : '', type: type.value,
        severity: sev.value, status: st.value, role: roleIn.value.trim(), note: note.value.trim() }, setErr) });
  }
  function bugStatus(b, statuses) {
    if (!statuses) return badge({ label: b.status, tone: b.open ? 'ri' : 'no' });
    return sel(statuses.map((x) => [x.key, x.label]), b.statusKey, { class: 'sel sm', 'aria-label': 'Trạng thái lỗi',
      onclick: (e) => e.stopPropagation(),
      onchange: (e) => {
        e.target.blur();
        act('bug-save', { id: b.id, bugId: b.bugId, type: b.typeKey, severity: b.sevName, status: e.target.value, role: b.role, note: b.note });
      } });
  }
  async function bugDelete(b) {
    if (await confirmBox('Xóa lỗi này?', b.type + ' trên ' + b.method + ' ' + b.path, 'Xóa lỗi', true)) act('bug-delete', { id: b.id, bugId: b.bugId });
  }
  const SEV = { critical: 'ba', high: 'ri', medium: 'wa', low: 'no', info: 'na' };

  // ------------------------------------------------------------------------------------------ page: Tổng quan
  function kpi(value, label, sub, href, warn) {
    const kids = [el('div', { class: 'v', text: value }), el('div', { class: 'l', text: label }), sub ? el('div', { class: 's', text: sub }) : null];
    const cls = 'card kpi' + (warn ? ' warn' : '');
    return href ? el('a', { class: cls, href }, kids) : el('div', { class: cls }, kids);
  }
  function todo(n, title, hint, href, action) {
    return el('div', { class: 'todo' }, el('span', { class: 'n' + (n ? '' : ' zero'), text: fmt(n) }),
      el('div', { class: 'grow' }, el('div', { text: title }), el('div', { class: 'h', text: hint })),
      el('a', { class: 'btn sm', href }, action));
  }
  function pageHome() {
    const s = S.sum;
    if (!s) return page(head('Tổng quan', 'Đang tải dữ liệu từ Burp...'));
    const c = s.counts;
    const xp = pct(s.excel.covered, s.excel.rows);
    const g = s.gate || {};
    return page(
      head('Tổng quan', ['Đích ghi API hiện tại: ', el('b', { text: captureDestLabel(s) }), s.capture ? '. Ghi API đang bật.' : '. Ghi API đang tắt.'],
        [btn('+ Ghi sẵn nút sắp bấm', () => openStageModal(), 'sub'),
          btn('Test quyền chưa chạy', () => act('api-act', { op: 'replay-untested', ids: [] }, 'untested'), 'sub', 'untested'),
          btn('+ Tạo nhánh', () => openCreateBranch())]),
      el('div', { class: 'kpis' },
        kpi(fmt(c.apis), 'API đã ghi', fmt(c.branches) + ' nhánh', '#/api'),
        kpi(fmt(s.tempPathCount || 0), 'Trong Temp Path', s.tempPathMode ? 'Đang bật hứng API mới' : 'Bấm để phân loại vào Path', '#/temp-path', s.tempPathCount > 0),
        kpi(fmt(c.tested) + ' / ' + fmt(c.apis), 'Đã Test quyền', c.apis ? pct(c.tested, c.apis) + '% số API' : null, '#/phan-quyen'),
        kpi(fmt(c.risk), 'Nghi lỗi', 'Vai trò không được thấy nhưng gọi được', '#/phan-quyen', c.risk > 0),
        kpi(fmt(c.bad), 'Lỗi quyền', 'Sai với quyền mong đợi', '#/phan-quyen', c.bad > 0),
        kpi(fmt(c.bugs), 'Lỗi đang mở', 'Đã ghi, chưa đóng', '#/loi', c.bugs > 0)),
      el('div', { class: 'grid2' },
        el('div', null, el('h2', { text: 'Cần làm ngay' }), el('div', { class: 'card' },
          todo(s.held, 'Đang dừng tại Proxy', 'Request đang chờ bạn sửa / cho qua / trả 200 giả / hủy', '#/cho-xu-ly', 'Xử lý'),
          todo(s.tempPathCount || 0, 'API trong Temp Path', 'API mới hứng vào vùng trống chờ bạn bỏ vào Path mong muốn', '#/temp-path', 'Phân loại'),
          todo(c.newApis, 'Chưa xếp nhánh', 'API mới chờ xác nhận nhánh', '#/cho-xu-ly', 'Xem'),
          todo(s.pushWaiting, 'Chờ đẩy', 'Tự đẩy đang hỏi: Đẩy hay Bỏ qua', '#/cho-xu-ly', 'Xem'),
          todo(c.bugs, 'Lỗi đang mở', 'Lỗi đã ghi, chưa sửa hoặc chưa đóng', '#/loi', 'Mở Lỗi'))),
        el('div', null, el('h2', { text: 'Trạng thái' }), el('div', { class: 'card pad' },
          el('dl', { class: 'kv' },
            el('dt', { text: 'Ghi API' }), el('dd', null, tag(s.capture ? 'Đang bật' : 'Đang tắt', s.capture ? 'ok' : 'no')),
            el('dt', { text: 'Temp Path' }), el('dd', null, tag(s.tempPathMode ? 'Đang bật hứng API' : 'Đang tắt', s.tempPathMode ? 'in' : 'no')),
            el('dt', { text: 'Tự gửi' }), el('dd', null, tag(s.autoSend ? 'Đang bật' : 'Đang tắt', s.autoSend ? 'ok' : 'no')),
            el('dt', { text: 'Cổng chặn' }), el('dd', { class: 'fg2', text: g.sentence || '-' }),
            el('dt', { text: 'Tài khoản' }), el('dd', { text: s.account }),
            el('dt', { text: 'Vai trò bật' }), el('dd', { class: 'num', text: fmt(c.enabledRoles) + ' / ' + fmt(c.roles) }),
            el('dt', { text: 'Server' }), el('dd', { text: s.server.ready ? s.server.line : 'Chưa cấu hình' }),
            el('dt', { text: 'Excel' }), el('dd', null, s.excel.loaded ? fmt(s.excel.covered) + ' / ' + fmt(s.excel.rows) + ' dòng đã gặp (' + xp + '%)' : 'Chưa nạp',
              s.excel.loaded ? el('progress', { class: 'prog', value: xp, max: '100', 'aria-label': 'Tỉ lệ Excel đã gặp' }) : null)),
          el('div', { class: 'btns note' }, btn('Nạp Excel', openExcel, 'sm'), btn('Đọc lại từ Server', () => act('server-fetch', {}, 'sfetch'), 'sm', 'sfetch'),
            btn('Cổng chặn & Dừng request', openGate, 'sm'))))));
  }

  // ------------------------------------------------------------------------------------------ page: API + Temp Path + detail
  const API_TABS = {
    all: (r) => !r.hidden,
    new: (r) => !r.hidden && (r.isNew || r.dup),
    risk: (r) => !r.hidden && r.risk,
    missing: (r) => !r.hidden && r.server && r.server.label === 'Thiếu trên server',
    hidden: (r) => r.hidden
  };
  const inBranch = (b, root) => !root || b === root || String(b).startsWith(root + ' >');
  function toggleRowCheck(vis, id, on, shift) {
    if (shift && S.lastChk != null) {
      const a = vis.findIndex((x) => x.id === S.lastChk);
      const b = vis.findIndex((x) => x.id === id);
      if (a >= 0 && b >= 0) {
        for (let i = Math.min(a, b); i <= Math.max(a, b); i++) {
          if (on) S.sel.add(vis[i].id); else S.sel.delete(vis[i].id);
        }
        S.lastChk = id;
        render();
        return;
      }
    }
    if (on) S.sel.add(id); else S.sel.delete(id);
    S.lastChk = id;
    render();
  }

  function pageApis(rows) {
    const s = S.sum;
    if (!rows) return page(head('API', 'Đang tải danh sách API...'));
    const all = rows;
    const t = tabOf('api', 'all');
    const q = S.q;
    const ids = new Set(all.map((r) => r.id));
    for (const id of [...S.sel]) if (!ids.has(id)) S.sel.delete(id);
    const shown = all.filter(API_TABS[t] || API_TABS.all).filter((r) => (!S.mf || r.method === S.mf) && inBranch(r.branch, S.bf))
      .filter((r) => has(q, r.method, r.path, r.branch, r.host, '#' + r.id));
    const vis = shown.slice(0, LIMIT);
    const roles = all.length ? all[0].cells.map((c) => c.role) : [];
    const cur = S.arg ? Number(S.arg) : null;
    const count = (k) => all.filter(API_TABS[k]).length;
    const headChk = el('input', { type: 'checkbox', 'aria-label': 'Chọn tất cả API đang hiện', checked: vis.length > 0 && vis.every((r) => S.sel.has(r.id)),
      onchange: (e) => { for (const r of vis) { if (e.target.checked) S.sel.add(r.id); else S.sel.delete(r.id); } render(); } });
    const tr = vis.map((r) => el('tr', {
      class: 'click' + (r.id === cur ? ' sel' : '') + (r.hidden ? ' dim' : ''), tabindex: '0', 'data-k': 'api:' + r.id,
      onclick: () => openApi(r.id),
      oncontextmenu: (ev) => apiCtx(ev, r),
      onkeydown: (e) => { if (e.key === 'Enter') openApi(r.id); }
    },
    el('td', { class: 'w-chk', onclick: (e) => e.stopPropagation() },
      el('input', { type: 'checkbox', 'aria-label': 'Chọn API #' + r.id, checked: S.sel.has(r.id),
        onclick: (e) => { e.stopPropagation(); toggleRowCheck(vis, r.id, e.target.checked, e.shiftKey); } })),
    el('td', { class: 'api' }, method(r.method), path(r.path),
      r.isNew ? el('span', { class: 'badge t-new', text: 'Mới' }) : null, r.dup ? el('span', { class: 'badge t-new', text: 'Trùng' }) : null,
      r.edited ? el('span', { class: 'badge t-new', text: 'Đã sửa' }) : null, r.bugs ? el('span', { class: 'badge t-ri gap', text: r.bugs + ' lỗi' }) : null),
    el('td', { class: 'mut nowrap trunc', title: r.branch, text: r.branch }),
    el('td', { class: 'mono num', text: statusTxt(r.status) }),
    r.cells.map((c) => el('td', { class: 'nowrap' }, badge(c))),
    el('td', { class: 'mut nowrap', text: r.excel || '-' }),
    el('td', { class: 'nowrap' }, badge(r.server))));
    const picked = [...S.sel];
    const main = page(
      head('API', ['Đích ghi API mới: ', el('b', { text: captureDestLabel(s) }), ' · Chuột phải vào bất kỳ dòng API nào để thao tác nhanh.'],
        [btn('+ Ghi sẵn nút sắp bấm', () => { S.stageOpen = true; drawChrome(); const n = $('#stageNameIn'); if (n) n.focus(); }, 'sub'),
          btn('Test quyền chưa chạy', () => act('api-act', { op: 'replay-untested', ids: [] }, 'untested'), 'sub', 'untested')]),
      tabs('api', [['all', 'Tất cả', count('all')], ['new', 'Mới', count('new')], ['risk', 'Nghi lỗi', count('risk')],
        ['missing', 'Thiếu trên server', count('missing')], ['hidden', 'Đã ẩn', count('hidden')]], 'all'),
      el('div', { class: 'toolbar' },
        el('div', { class: 'chips', role: 'group', 'aria-label': 'Lọc theo method' }, [''].concat(METHODS).map((m) =>
          el('button', { type: 'button', class: 'chip' + (S.mf === m ? ' active' : ''), 'aria-pressed': String(S.mf === m),
            onclick: () => { S.mf = m; render(); } }, m || 'Mọi method'))),
        sel(branchOptions(true), S.bf, { class: 'sel sm', 'aria-label': 'Lọc theo nhánh',
          onchange: (e) => { S.bf = e.target.value; e.target.blur(); render(); } })),
      picked.length ? el('div', { class: 'bulkbar' }, el('span', null, 'Đã chọn ', el('b', { text: fmt(picked.length) }), ' API (Shift+Click để chọn dải)'),
        el('div', { class: 'btns' },
          btn('Xác nhận', () => apiOp('confirm', picked), 'sm sub', 'api:confirm'),
          btn('Bỏ vào Path / Button...', () => openAssignModal(picked), 'sm pri'),
          btn('Về Temp Path', () => act('temp-assign', { ids: picked, target: (s && s.tempPathName) || 'Temp Path', confirm: false }, 'tomv'), 'sm'),
          btn('Test quyền', () => apiOp('replay', picked), 'sm', 'api:replay'),
          btn('Repeater', () => apiOp('repeater', picked), 'sm', 'api:repeater'),
          t === 'hidden' ? btn('Hiện lại', () => apiOp('show', picked), 'sm', 'api:show') : btn('Ẩn', () => apiOp('hide', picked), 'sm', 'api:hide'),
          btn('Xóa', () => apiDelete(picked), 'sm danger'),
          btn('Bỏ chọn', () => { S.sel.clear(); render(); }, 'sm'))) : null,
      table([headChk, { t: 'API' }, { t: 'Nhánh' }, { t: 'Status' }, ...roles.map((r) => ({ t: r, c: 'nowrap' })), { t: 'Excel' }, { t: 'Server' }], tr, {
        empty: all.length ? null : empty('Chưa có API nào', 'Bật Ghi API ở thanh trên rồi duyệt web cần test qua Burp. API sẽ hiện ở đây.'),
        foot: [el('span', { class: 'num', text: 'Đang hiện ' + fmt(vis.length) + ' / ' + fmt(shown.length) + ' API'
          + (shown.length > LIMIT ? ' (giới hạn ' + fmt(LIMIT) + ' dòng, hãy lọc thêm)' : '') }), el('span', { text: s ? s.autoPush : '' })]
      }));
    return cur ? [main, detail()] : main;
  }

  // ------------------------------------------------------------------------------------------ page: Temp Path (additive staging)
  function pageTempPath(rows) {
    const s = S.sum;
    if (!rows) return page(head('Temp Path', 'Đang tải vùng hứng API tạm...'));
    const tempName = (s && s.tempPathName) || 'Temp Path';
    const nonTempBranches = ((s && s.branchesList) || []).filter((b) => b !== tempName && !b.startsWith(tempName + ' >'));
    if (!S.tempForm.target && nonTempBranches.length) {
      S.tempForm.target = (s && s.branch && s.branch !== tempName) ? s.branch : nonTempBranches[0];
    }
    const allTemp = rows.filter((r) => !r.hidden && inBranch(r.branch, tempName));
    const liveIds = new Set(allTemp.map((r) => r.id));
    for (const id of [...S.sel]) if (!liveIds.has(id)) S.sel.delete(id);
    const q = S.q;
    const shown = allTemp.filter((r) => (!S.mf || r.method === S.mf) && has(q, r.method, r.path, r.host, '#' + r.id));
    const vis = shown.slice(0, LIMIT);
    const cur = S.arg ? Number(S.arg) : null;
    const picked = [...S.sel];

    const tf = S.tempForm;
    const targetIn = inp(tf.target, { list: 'dlTempDest', placeholder: 'Chọn hoặc gõ nhánh đích (vd: Đơn hàng)', 'data-k': 'tp:target',
      oninput: (e) => { tf.target = e.target.value; updateDestPreview(); } });
    const ntSel = sel([['', 'Bỏ thẳng vào nhánh đích']].concat(NODE_OPTS), tf.nodeType || '', { 'data-k': 'tp:nt',
      onchange: (e) => { tf.nodeType = e.target.value; render(); } });
    const lblIn = inp(tf.label, { placeholder: 'Tên nút con (vd: A → button "A")', 'data-k': 'tp:lbl',
      oninput: (e) => { tf.label = e.target.value; updateDestPreview(); } });
    const destPrev = el('span', { class: 'mono fhint' });
    function computedDest() {
      const base = tf.target.trim();
      const leaf = tf.nodeType ? formatLeafPreview(tf.nodeType, tf.label) : '';
      return leaf ? (base ? base + ' > ' + leaf : leaf) : base;
    }
    function updateDestPreview() {
      const d = computedDest();
      destPrev.textContent = d ? ('→ Đích sẽ bỏ vào: ' + d) : '→ Chọn nhánh đích bên trên';
    }
    updateDestPreview();

    const doQuickAssign = async (idsToMove) => {
      if (!idsToMove.length) { toast('Tích chọn ít nhất 1 API trong Temp Path trước', true); return; }
      if (!tf.target.trim() && !(tf.nodeType && tf.label.trim())) { targetIn.focus(); toast('Chọn hoặc gõ nhánh đích cần bỏ vào', true); return; }
      if (tf.nodeType && !tf.label.trim()) { lblIn.focus(); toast('Nhập tên nút con hoặc đổi sang "Bỏ thẳng vào nhánh đích"', true); return; }
      const r = await act('temp-assign', {
        ids: idsToMove,
        target: tf.target.trim(),
        nodeType: tf.nodeType,
        label: tf.nodeType ? tf.label.trim() : '',
        confirm: true
      }, 'tpassign');
      if (r && r.ok !== false) { S.sel.clear(); tf.label = ''; render(); }
    };
    onEnter(targetIn, () => doQuickAssign(picked.length ? picked : vis.map((x) => x.id)));
    onEnter(lblIn, () => doQuickAssign(picked.length ? picked : vis.map((x) => x.id)));

    const headChk = el('input', { type: 'checkbox', 'aria-label': 'Chọn tất cả API trong Temp Path', checked: vis.length > 0 && vis.every((r) => S.sel.has(r.id)),
      onchange: (e) => { for (const r of vis) { if (e.target.checked) S.sel.add(r.id); else S.sel.delete(r.id); } render(); } });
    const tr = vis.map((r) => el('tr', {
      class: 'click' + (r.id === cur ? ' sel' : ''), tabindex: '0', 'data-k': 'tpapi:' + r.id,
      onclick: () => openApi(r.id),
      oncontextmenu: (ev) => apiCtx(ev, r),
      onkeydown: (e) => { if (e.key === 'Enter') openApi(r.id); }
    },
    el('td', { class: 'w-chk', onclick: (e) => e.stopPropagation() },
      el('input', { type: 'checkbox', 'aria-label': 'Chọn API #' + r.id, checked: S.sel.has(r.id),
        onclick: (e) => { e.stopPropagation(); toggleRowCheck(vis, r.id, e.target.checked, e.shiftKey); } })),
    el('td', { class: 'mono mut num nowrap', text: '#' + r.id }),
    el('td', { class: 'api' }, method(r.method), path(r.path)),
    el('td', { class: 'mono mut nowrap', text: r.host }),
    el('td', { class: 'mono num', text: statusTxt(r.status) }),
    el('td', { class: 'mut nowrap', text: time(r.created) }),
    el('td', { class: 'nowrap', onclick: (e) => e.stopPropagation() }, el('div', { class: 'btns' },
      btn('Bỏ vào Path đã chọn', () => doQuickAssign([r.id]), 'xs sub'),
      btn('Chọn Path khác...', () => openAssignModal([r.id]), 'xs'),
      btn('Xóa', () => apiDelete([r.id]), 'xs danger')))));

    const on = !!(s && s.tempPathMode);
    const main = page(
      head('Temp Path (Vùng trống hứng API mới)',
        'Tính năng cộng thêm: khi bật Temp Path, mọi API mới đi qua Proxy sẽ chảy vào vùng trống này trước để bạn lọc, xem Raw Request rồi tự tay nhặt bỏ vào đúng nhánh / button mong muốn.',
        [btn(on ? 'Đang hứng API vào Temp Path (Bấm để tắt)' : 'Bật hứng API mới vào Temp Path',
          () => act('temp-mode', { on: !on }, 'tmode'), on ? 'pri' : 'sub', 'tmode'),
        allTemp.length ? btn('Test quyền các API này', () => apiOp('replay', allTemp.map((x) => x.id)), 'sm') : null]),
      el('div', { class: 'card pad assign-card' },
        el('div', { class: 'btns' },
          el('b', { text: 'Lựa API bỏ vào Path mong muốn' }),
          destPrev),
        nonTempBranches.length ? el('div', { class: 'quick-paths' },
          el('span', { class: 'fhint', text: 'Nhánh có sẵn:' }),
          nonTempBranches.slice(0, 14).map((b) => el('button', {
            type: 'button', class: 'chip' + (tf.target === b ? ' active' : ''),
            onclick: () => { tf.target = b; render(); }
          }, b))) : null,
        el('div', { class: 'assign-grid' },
          field('Nhánh đích / Nhánh cha', targetIn),
          field('Gắn nút con?', ntSel),
          tf.nodeType ? field('Tên nút con (vd: A)', lblIn) : el('div', { class: 'fhint', text: 'Sẽ chuyển thẳng vào nhánh đích đã chọn.' }),
          el('div', { class: 'btns' },
            btn(picked.length ? ('Bỏ ' + fmt(picked.length) + ' API đã chọn vào Path') : ('Bỏ tất cả (' + fmt(vis.length) + ') vào Path'),
              () => doQuickAssign(picked.length ? picked : vis.map((x) => x.id)), 'pri', 'tpassign', { disabled: !vis.length }))),
        branchDatalist('dlTempDest')),
      el('div', { class: 'toolbar' },
        el('div', { class: 'chips', role: 'group', 'aria-label': 'Lọc theo method' }, [''].concat(METHODS).map((m) =>
          el('button', { type: 'button', class: 'chip' + (S.mf === m ? ' active' : ''), 'aria-pressed': String(S.mf === m),
            onclick: () => { S.mf = m; render(); } }, m || 'Mọi method'))),
        picked.length ? el('div', { class: 'btns' },
          el('span', { class: 'fhint', text: 'Đã chọn ' + fmt(picked.length) + ' API:' }),
          btn('Chọn Path trong hộp thoại...', () => openAssignModal(picked), 'xs sub'),
          btn('Ẩn', () => apiOp('hide', picked), 'xs'),
          btn('Xóa', () => apiDelete(picked), 'xs danger'),
          btn('Bỏ chọn', () => { S.sel.clear(); render(); }, 'xs')) : null),
      table([headChk, '#', 'API', 'Host', 'Status', 'Lúc bắt', 'Thao tác nhanh'], tr, {
        sk: 't:temp',
        empty: empty('Temp Path đang trống', on
          ? 'Đang bật hứng API mới vào Temp Path — hãy thao tác trên trang web mục tiêu, các API mới sẽ tự chảy vào đây để bạn lựa chọn.'
          : 'Bật nút "Temp Path" ở thanh trên cùng (hoặc nút bên trên) khi bạn muốn API mới chảy vào vùng trống này trước khi xếp vào cây nhánh.',
        !on ? btn('Bật hứng API vào Temp Path ngay', () => act('temp-mode', { on: true }, 'tmode'), 'pri') : null)
      }));
    return cur ? [main, detail()] : main;
  }

  function requestFor(d, role) {
    if (role === CRAWL) return d.request || '';
    const t = d.tests.find((x) => !x.crawl && x.role === role);
    return t && t.request ? t.request : d.request || '';
  }
  function responseFor(d, role) {
    if (role === CRAWL) return d.response || '';
    const t = d.tests.find((x) => !x.crawl && x.role === role);
    return t ? t.response || '' : '';
  }
  function splitHttp(raw) {
    const s = String(raw || '');
    let i = s.indexOf('\r\n\r\n');
    let n = 4;
    if (i < 0) { i = s.indexOf('\n\n'); n = 2; }
    return i < 0 ? [s, ''] : [s.slice(0, i), s.slice(i + n)];
  }
  function prettyHttp(raw, sep) {
    const [h, b] = splitHttp(raw);
    const t = b.trim();
    if (!t || !/^[[{]/.test(t)) return null;
    try { return h + (sep || '\n\n') + JSON.stringify(JSON.parse(t), null, 2); } catch (e) { return null; }
  }

  function detail() {
    const d = S.detail;
    const backHref = '#/' + (S.route === 'temp-path' ? 'temp-path' : 'api');
    const shell = (...k) => el('aside', { class: 'aside', 'aria-label': 'Chi tiết API', 'data-sk': 'aside' }, k);
    if (!d) return shell(el('p', { class: 'mut', text: 'Đang tải chi tiết API...' }));
    if (d.gone) return shell(empty('Không mở được API này', 'API có thể đã bị xóa trong Burp.'), el('div', { class: 'btns' }, el('a', { class: 'btn', href: backHref }, 'Đóng')));
    const ids = [d.id];
    const dt = tabOf('dt', 'tong');
    let body;
    if (dt === 'sua') body = dtComposer(d);
    else if (dt === 'resp') body = dtResponse(d);
    else if (dt === 'loi') body = dtBugs(d);
    else body = dtOverview(d);
    return shell(
      el('div', { class: 'aside-hd' },
        el('div', { class: 'btns' }, method(d.method), el('span', { class: 'mono mut num', text: '#' + d.id }),
          d.hidden ? tag('Đã ẩn', 'no') : null, d.isNew ? tag('Mới', 'in') : null, d.dup ? tag('Trùng', 'wa') : null, d.edited ? tag('Đã sửa', 'in') : null),
        el('a', { class: 'btn sm', href: backHref, 'data-k': 'close' }, 'Đóng')),
      el('div', { class: 'aside-path', text: d.path }),
      el('div', { class: 'aside-actions' },
        btn('Test quyền', () => apiOp('replay', ids), 'sm pri', 'api:replay'),
        btn('Bỏ vào Path...', () => openAssignModal(ids), 'sm sub'),
        d.isNew ? btn('Xác nhận', () => apiOp('confirm', ids), 'sm sub', 'api:confirm') : null,
        d.dup ? btn('Giữ bản trùng', () => apiOp('keep-dup', ids), 'sm sub', 'api:keep-dup') : null,
        btn('Repeater', () => apiOp('repeater', ids), 'sm', 'api:repeater'),
        btn('cURL', () => copyApiCurl(d.id), 'sm'),
        d.hidden ? btn('Hiện lại', () => apiOp('show', ids), 'sm', 'api:show') : btn('Ẩn', () => apiOp('hide', ids), 'sm', 'api:hide'),
        btn('Xóa', () => apiDelete(ids), 'sm danger')),
      tabs('dt', [['tong', 'Tổng quan'], ['sua', 'Sửa & gửi thử'], ['resp', 'Response'], ['loi', 'Lỗi & nhật ký', d.bugList.length || null]], 'tong', true),
      body);
  }
  function dtOverview(d) {
    const ids = [d.id];
    return [
      el('dl', { class: 'kv' },
        el('dt', { text: 'Nhánh' }), el('dd', { text: d.branch }),
        el('dt', { text: 'Host' }), el('dd', { class: 'mono', text: d.host + ':' + d.port + (d.secure ? ' (TLS)' : '') }),
        el('dt', { text: 'URL' }), el('dd', { class: 'mono', text: d.url }),
        el('dt', { text: 'Status gốc' }), el('dd', { class: 'num' }, tag(statusTxt(d.status), toneOf(d.status)), ' ', fmt(d.len) + ' byte'),
        el('dt', { text: 'Excel' }), el('dd', { text: d.excel || 'Không có trong Excel' }),
        el('dt', { text: 'Server' }), el('dd', null, badge(d.server)),
        el('dt', { text: 'Nguồn' }), el('dd', { text: d.source || '-' }),
        el('dt', { text: 'Ghi lúc' }), el('dd', { text: time(d.created) || '-' })),
      el('h2', { text: 'Test quyền theo vai trò' }),
      d.tests.length ? el('div', { class: 'list' }, d.tests.map((t) => el('div', { class: 'li' },
        el('div', { class: 'grow' }, el('div', { class: 'trunc', title: t.role, text: t.role }),
          t.error ? el('div', { class: 'ferr', text: t.error }) : t.hint && !t.crawl ? el('div', { class: 'fhint trunc', title: t.hint, text: t.hint }) : null),
        el('span', { class: 'mono mut num', text: statusTxt(t.status) }),
        t.crawl ? tag('Gốc', 'no') : badge(t),
        btn('Test lại', () => apiOp('replay', ids, { roles: [t.role] }), 'xs', 'rp:' + t.role))))
        : empty('Chưa có kết quả', 'Bấm Test quyền để gửi request này bằng từng vai trò đang bật.')
    ];
  }
  function dtComposer(d) {
    const roles = uniq([CRAWL].concat(d.tests.filter((t) => !t.crawl).map((t) => t.role), (S.sum && S.sum.rolesList) || []));
    let role = S.comp.role || CRAWL;
    if (!roles.includes(role)) role = CRAWL;
    const key = d.id + '|' + role;
    if (S.comp.key !== key) S.comp = { key, role, text: requestFor(d, role), res: null, sending: false };
    const c = S.comp;
    const ed = el('textarea', { class: 'code-ed', spellcheck: 'false', 'aria-label': 'Request thô', 'data-k': 'comp', 'data-sk': 'comp', rows: '16',
      oninput: (e) => { c.text = e.target.value; } });
    ed.value = c.text;
    const truncated = c.text.includes('[... cắt bớt sau');
    const res = c.res;
    return [
      el('div', { class: 'toolbar' },
        el('div', { class: 'field grow' }, el('span', { class: 'flabel', text: 'Gửi bằng vai trò' }),
          sel(roles.map((r) => [r, r]), role, { class: 'sel sm', 'aria-label': 'Vai trò dùng để gửi',
            onchange: (e) => { S.comp.role = e.target.value; e.target.blur(); render(); } }))),
      el('div', { class: 'field' }, el('span', { class: 'flabel', text: 'Request (sửa trực tiếp, hiển thị đầy đủ token / cookie)' }), ed,
        truncated ? el('span', { class: 'ferr', text: 'Request quá dài nên đã bị cắt bớt khi hiển thị. Đừng gửi / lưu bản này.' }) : null),
      el('div', { class: 'btns note' },
        btn(c.sending ? 'Đang gửi...' : 'Gửi thử ngay', () => composerSend(d), 'pri', null, { disabled: c.sending }),
        btn('Lưu vào API', () => act('composer-save', { id: d.id, role: role === CRAWL ? '' : role, request: c.text,
          response: res && res.ok && !String(res.response || '').includes('[... cắt bớt sau') ? res.response : '' }, 'csave'), 'sub', 'csave'),
        btn('Định dạng JSON', () => { const p = prettyHttp(c.text, '\r\n\r\n'); if (p) { c.text = p; render(); } else toast('Body không phải JSON', true); }, 'sm'),
        btn('Nạp lại', () => { c.text = requestFor(d, role); c.res = null; render(); }, 'sm'),
        d.edited ? btn('Khôi phục request lúc bắt', () => apiOp('restore-orig', [d.id]), 'sm', 'api:restore-orig') : null,
        btn('Chép', () => copy(c.text), 'sm')),
      res ? [el('h2', { text: 'Kết quả gửi thử' }),
        el('div', { class: 'btns' }, tag(res.ok ? 'HTTP ' + statusTxt(res.status) : 'Lỗi gửi', res.ok ? toneOf(res.status) : 'ba'),
          el('span', { class: 'mono mut num', text: fmt(res.elapsedMs) + ' ms · ' + fmt(res.bodyLength) + ' byte' }),
          btn('Chép response', () => copy(res.response), 'xs')),
        res.ok ? null : el('div', { class: 'ferr', text: res.note }),
        el('pre', { class: 'code', 'data-sk': 'pre:cres', text: (S.pretty && prettyHttp(res.response)) || res.response || '(không có response)' })] : null
    ];
  }
  async function composerSend(d) {
    const c = S.comp;
    if (c.sending) return;
    if (!c.text.trim()) { toast('Request đang trống', true); return; }
    c.sending = true;
    render();
    try {
      const r = await post('composer-send', { id: d.id, role: c.role === CRAWL ? '' : c.role, request: c.text });
      c.res = r;
      toast(r.note, !r.ok);
    } catch (e) { toast(e.message, true); }
    c.sending = false;
    render();
    refresh(true);
  }
  function dtResponse(d) {
    const roles = [CRAWL].concat(d.tests.filter((t) => !t.crawl).map((t) => t.role));
    if (!roles.includes(S.respRole)) S.respRole = CRAWL;
    const raw = responseFor(d, S.respRole);
    const pretty = S.pretty ? prettyHttp(raw) : null;
    const pc = chk('Định dạng JSON', S.pretty, { onchange: (e) => { S.pretty = e.target.checked; render(); } });
    return [
      el('div', { class: 'toolbar' },
        el('div', { class: 'chips' }, roles.map((r) => el('button', { type: 'button', class: 'chip' + (S.respRole === r ? ' active' : ''),
          onclick: () => { S.respRole = r; render(); } }, r))),
        el('div', { class: 'btns' }, pc.box, btn('Chép', () => copy(raw), 'xs'))),
      el('pre', { class: 'code', 'data-sk': 'pre:resp', text: pretty || raw || '(chưa có response cho vai trò này)' }),
      el('h2', { text: 'Request của vai trò này' }),
      el('pre', { class: 'code', 'data-sk': 'pre:req', text: requestFor(d, S.respRole) || '(không có)' })
    ];
  }
  function dtBugs(d) {
    if (!S.bugMeta) bugMeta().then(() => render(), () => {});
    const statuses = S.bugMeta ? S.bugMeta.statuses : null;
    return [
      el('div', { class: 'toolbar' }, el('h2', { class: 'grow', text: 'Lỗi đã ghi (' + d.bugList.length + ')' }), btn('+ Ghi lỗi', () => openBug(d.id, null), 'sm pri')),
      d.bugList.length ? el('div', { class: 'list' }, d.bugList.map((b) => el('div', { class: 'li col' },
        el('div', { class: 'btns' }, tag(b.severity, SEV[b.sevKey] || 'no'), el('b', { text: b.type }), el('span', { class: 'mono mut', text: b.code }),
          b.role ? tag(b.role, 'in') : null),
        b.note ? el('div', { class: 'fg2', text: b.note }) : null,
        el('div', { class: 'btns' }, bugStatus(b, statuses), el('span', { class: 'fhint grow', text: (b.by ? b.by + ' · ' : '') + time(b.at) }),
          btn('Sửa', () => openBug(d.id, b), 'xs'), btn('Xóa', () => bugDelete(b), 'xs danger')))))
        : el('p', { class: 'mut', text: 'Chưa ghi lỗi nào trên API này.' }),
      el('h2', { text: 'Nhật ký API' }),
      d.log.length ? el('div', { class: 'list' }, d.log.slice(-40).reverse().map((l) =>
        el('div', { class: 'li' }, el('span', { class: 'mono mut nowrap', text: l.time }), el('span', { class: 'grow', text: l.text }))))
        : el('p', { class: 'mut', text: 'Chưa có nhật ký.' })
    ];
  }

  // ------------------------------------------------------------------------------------------ page: Nhánh
  function openRename(b) {
    const leaf = inp(b.leaf);
    const full = inp(b.name, { list: 'dlRename' });
    const fullMode = chk('Đổi cả đường dẫn (chuyển hoặc gộp vào nhánh khác)', false);
    const fLeaf = field('Tên mới', leaf, 'Chỉ đổi phần cuối: ' + b.name);
    const fFull = field('Đường dẫn mới', full, 'Trùng tên nhánh đã có thì sẽ gộp vào nhánh đó.');
    const preview = el('div', { class: 'note', 'aria-live': 'polite' });
    let timer = null;
    const body = () => ({ oldPath: b.name, newLeaf: leaf.value.trim(), fullPath: full.value.trim(), fullMode: fullMode.input.checked });
    const doPreview = () => {
      clearTimeout(timer);
      timer = setTimeout(async () => {
        try {
          const p = await post('branch-rename', Object.assign(body(), { previewOnly: true }));
          preview.replaceChildren(p.ok
            ? el('span', null, 'Sau khi đổi: ', el('b', { class: 'mono', text: p.newPath }), ' · ' + fmt(p.subBranches) + ' nhánh con · ' + fmt(p.apis) + ' API',
              p.merges ? el('span', { class: 'ferr', text: ' · Sẽ gộp vào nhánh đã có' }) : null)
            : el('span', { class: 'ferr', text: p.note || 'Tên chưa hợp lệ' }));
        } catch (e) { preview.textContent = e.message; }
      }, 220);
    };
    const sync = () => { fLeaf.hidden = fullMode.input.checked; fFull.hidden = !fullMode.input.checked; doPreview(); };
    leaf.addEventListener('input', doPreview);
    full.addEventListener('input', doPreview);
    fullMode.input.addEventListener('change', sync);
    sync();
    modalForm({ title: 'Đổi tên / gộp nhánh', okLabel: 'Đổi nhánh', enter: [leaf, full],
      body: [el('div', { class: 'field' }, fullMode.box), fLeaf, fFull, branchDatalist('dlRename'), preview],
      onOk: (setErr) => submit('branch-rename', body(), setErr) });
  }
  async function deleteBranch(b) {
    const del = chk('Xóa luôn các API trong nhánh (không chọn: API chuyển lên nhánh cha)', false);
    const ok = await confirmBox('Xóa nhánh "' + b.name + '"?', 'Nhánh này và ' + fmt(b.totalApis) + ' API bên trong (gồm nhánh con) sẽ bị ảnh hưởng.', 'Xóa nhánh', true,
      el('div', { class: 'field' }, del.box));
    if (ok) act('branch-delete', { path: b.name, deleteApis: del.input.checked });
  }
  function pageBranches(d) {
    const q = S.q;
    const list = (d ? d.list : []).filter((b) => has(q, b.name, b.nodeType));
    return page(
      head('Nhánh', ['Nhánh đang ghi: ', el('b', { text: d ? d.active : '' }), ' · Chuột phải vào nhánh để ghi sẵn nút (button "A"), đổi loại Node hoặc phân quyền theo nhánh.'],
        [btn('+ Ghi sẵn nút sắp bấm', () => openStageModal(d ? d.active : ''), 'sub'),
          btn('+ Tạo nhánh', () => openCreateBranch(), 'pri')]),
      table(['Nhánh', { t: 'Loại Node', c: 'nowrap' }, { t: 'API', c: 'nowrap' }, { t: 'Lỗi mở', c: 'nowrap' }, { t: 'Chưa xếp', c: 'nowrap' }, { t: 'Tạo lúc', c: 'nowrap' }, { t: '', c: 'nowrap' }],
        list.map((b) => el('tr', {
          class: b.active ? 'sel' : null,
          'data-depth': String(Math.min(5, b.depth)),
          oncontextmenu: (ev) => branchCtx(ev, b)
        },
        el('td', null, el('div', { class: 'br-cell' }, b.depth ? el('span', { class: 'br-indent', text: '└' }) : null,
          nodeBadge(b.nodeType || 'folder'),
          el('span', { class: 'trunc', title: b.name, text: b.leaf }),
          b.temp ? el('span', { class: 'badge t-in gap', text: 'Vùng hứng tạm' }) : null,
          b.active ? el('span', { class: 'badge t-ok gap', text: 'Đang ghi' }) : null)),
        el('td', { class: 'nowrap' }, btn(b.nodeType || 'folder', () => openNodeTypeModal(b), 'xs')),
        el('td', { class: 'num nowrap', title: 'Trong nhánh / gồm cả nhánh con', text: fmt(b.apis) + (b.totalApis !== b.apis ? ' / ' + fmt(b.totalApis) : '') }),
        el('td', { class: 'num', text: b.bugs ? fmt(b.bugs) : '' }),
        el('td', { class: 'num', text: b.waiting ? fmt(b.waiting) : '' }),
        el('td', { class: 'mut nowrap', text: time(b.created) }),
        el('td', { class: 'nowrap' }, el('div', { class: 'btns' },
          b.active ? null : btn('Ghi vào đây', () => act('branch-select', { name: b.name }), 'xs sub'),
          btn('+ Nút chờ', () => openStageModal(b.name), 'xs', null, { title: 'Ghi sẵn nút sắp bấm dưới nhánh này (vd: button "A")' }),
          btn('Xem API', () => { if (b.temp) location.hash = '#/temp-path'; else { S.bf = b.name; S.tab.api = 'all'; location.hash = '#/api'; } }, 'xs'),
          btn('Đổi tên', () => openRename(b), 'xs'),
          b.depth === 0 && b.name === 'Toppage' ? null : btn('Xóa', () => deleteBranch(b), 'xs danger'))))),
        { empty: empty('Chưa có nhánh', 'Tạo nhánh trước khi crawl để API được xếp đúng chỗ.', btn('+ Tạo nhánh', () => openCreateBranch(), 'pri')) }));
  }

  // ------------------------------------------------------------------------------------------ page: Phân quyền
  function pageMatrix(d) {
    const q = S.q;
    const t = tabOf('pq', 'find');
    const finds = (d ? d.findings : []).filter((f) => has(q, f.method, f.path, f.branch, f.role));
    const rows = (d ? d.rows : []).filter((r) => has(q, r.method, r.path, r.branch));
    const roles = d ? d.roles : [];
    let body;
    if (t === 'find') {
      body = table(['Mã', 'API', 'Nhánh', 'Vai trò', 'Kết luận', { t: 'Status', c: 'nowrap' }, { t: 'Giống', c: 'nowrap' }],
        finds.map((f) => el('tr', { class: 'click', tabindex: '0', title: f.evidence, onclick: () => openApi(f.id),
          oncontextmenu: (ev) => apiCtx(ev, f), onkeydown: (e) => { if (e.key === 'Enter') openApi(f.id); } },
        el('td', { class: 'mono mut nowrap', text: f.case }), el('td', { class: 'api' }, method(f.method), path(f.path)),
        el('td', { class: 'mut nowrap trunc', text: f.branch }), el('td', { class: 'nowrap', text: f.role }), el('td', null, badge(f.verdict)),
        el('td', { class: 'mono num', text: statusTxt(f.status) }), el('td', { class: 'num', text: f.similar + '%' }))),
        { empty: empty('Chưa có nghi lỗi', 'Khi Test quyền thấy vai trò gọi được API mà nó không được thấy, dòng đó hiện ở đây.') });
    } else {
      body = table([{ t: 'API' }, { t: 'Nhánh' }, ...roles.map((r) => ({ t: r, c: 'nowrap' }))],
        rows.slice(0, LIMIT).map((r) => el('tr', { class: 'click', tabindex: '0', onclick: () => openApi(r.id),
          oncontextmenu: (ev) => apiCtx(ev, r), onkeydown: (e) => { if (e.key === 'Enter') openApi(r.id); } },
        el('td', { class: 'api' }, method(r.method), path(r.path)), el('td', { class: 'mut nowrap trunc', text: r.branch }),
        r.cells.map((c) => el('td', { class: 'nowrap' }, badge(c))))),
        { empty: empty('Chưa có API', 'Ghi API rồi Test quyền để thấy bảng này.') });
    }
    return page(
      head('Phân quyền', 'Mỗi vai trò gọi lại từng API. OK, Chặn là đúng mong đợi; Nghi lỗi, Lỗi quyền cần xem kỹ. Chuột phải vào dòng để thao tác nhanh.',
        [btn('Phạm vi vai trò theo Nhánh / API...', () => openRoleScopeModal('BRANCH', []), 'sm'),
          btn('Test quyền chưa chạy', () => act('api-act', { op: 'replay-untested', ids: [] }, 'untested'), 'sub', 'untested'),
          btn('Test lại tất cả', async () => {
            if (await confirmBox('Test lại toàn bộ?', 'Mọi API sẽ được gửi lại bằng tất cả vai trò đang bật. Có thể tốn thời gian và tạo nhiều request.', 'Test lại tất cả')) {
              act('api-act', { op: 'replay-all', ids: [] }, 'replayall');
            }
          }, null, 'replayall')]),
      tabs('pq', [['find', 'Có vấn đề', finds.length], ['all', 'Ma trận', rows.length]], 'find'), body,
      el('p', { class: 'note', text: 'Vai trò đã crawl: ' + (d && d.crawled.length ? d.crawled.join(', ') : 'chưa có') + '. Vai trò chưa crawl hiện "Chưa crawl" khi gọi được.' }));
  }

  // ------------------------------------------------------------------------------------------ page: Lỗi
  function pageBugs(d) {
    const q = S.q;
    const t = tabOf('bug', 'open');
    const all = d ? d.list : [];
    const list = all.filter((b) => t === 'all' || b.open).filter((b) => has(q, b.type, b.path, b.role, b.note, b.branch, b.status));
    return page(
      head('Lỗi', 'Lỗi đã ghi trên API: đổi trạng thái ngay trong bảng, bấm dòng để mở API.', [btn('+ Ghi lỗi mới', () => openBug(null, null), 'pri')]),
      tabs('bug', [['open', 'Đang mở', all.filter((b) => b.open).length], ['all', 'Tất cả', all.length]], 'open'),
      table([{ t: 'Mức', c: 'nowrap' }, 'Loại', 'API', 'Vai trò', 'Trạng thái', 'Ghi chú', { t: 'Người ghi', c: 'nowrap' }, ''],
        list.map((b) => el('tr', { class: 'click', tabindex: '0', onclick: () => openApi(b.id), oncontextmenu: (ev) => apiCtx(ev, b) },
          el('td', null, tag(b.severity, SEV[b.sevKey] || 'no')),
          el('td', null, b.type, el('div', { class: 'mono mut', text: b.code })),
          el('td', { class: 'api' }, method(b.method), path(b.path)),
          el('td', { class: 'nowrap', text: b.role || '-' }),
          el('td', { onclick: (e) => e.stopPropagation() }, bugStatus(b, d.statuses)),
          el('td', { class: 'wrap', text: b.note }),
          el('td', { class: 'mut nowrap', text: (b.by || '') + (b.at ? ' · ' + time(b.at) : '') }),
          el('td', { class: 'nowrap', onclick: (e) => e.stopPropagation() }, el('div', { class: 'btns' },
            btn('Sửa', () => openBug(b.id, b), 'xs'), btn('Xóa', () => bugDelete(b), 'xs danger'))))),
        { empty: empty(t === 'open' ? 'Không có lỗi đang mở' : 'Chưa ghi lỗi nào', 'Ghi lỗi từ chi tiết API hoặc bấm "Ghi lỗi mới".') }));
  }

  // ------------------------------------------------------------------------------------------ page: Vai trò (Fine-grained Role Studio)
  function splitCookiesInRules(rules) {
    let changed = 0;
    const out = [];
    for (const h of rules) {
      if ((h.mode || 'REPLACE') === 'REPLACE' && low(h.name).trim() === 'cookie' && String(h.value || '').includes('=')) {
        const parts = String(h.value).split(';').map((s) => s.trim()).filter(Boolean);
        let added = 0;
        for (const p of parts) {
          const eq = p.indexOf('=');
          if (eq > 0) {
            out.push({ mode: 'COOKIE_SET', name: p.slice(0, eq).trim(), value: p.slice(eq + 1).trim() });
            added++;
          }
        }
        if (added > 0) { changed++; continue; }
      }
      out.push(h);
    }
    return { out, changed };
  }

  function mergeCookieSetInRules(rules) {
    const pairs = [];
    const rest = [];
    for (const h of rules) {
      if (h.mode === 'COOKIE_SET' && String(h.name || '').trim()) {
        pairs.push(String(h.name).trim() + '=' + String(h.value || ''));
      } else rest.push(h);
    }
    if (pairs.length) rest.push({ mode: 'REPLACE', name: 'Cookie', value: pairs.join('; ') });
    return { out: rest, count: pairs.length };
  }

  function openRoleScopeModal(initScope, initTargets) {
    const roles = (S.sum && S.sum.rolesList) || [];
    if (!roles.length) { toast('Thêm vai trò trước khi cấu hình phạm vi', true); return; }
    const scope = sel([
      ['BRANCH', 'Theo Nhánh (áp cho nhánh & các nhánh con)'],
      ['API', 'Theo API cụ thể (danh sách ID)'],
      ['GLOBAL', 'Toàn bộ Workspace']
    ], initScope || 'BRANCH');
    const actSel = sel([['1', 'BẬT các vai trò đã chọn ở phạm vi này'], ['0', 'TẮT (bỏ qua) các vai trò đã chọn ở phạm vi này']], '1');
    const branchIn = inp((initScope === 'BRANCH' && initTargets && initTargets[0]) || (S.sum && S.sum.branch) || 'Toppage',
      { list: 'dlScopeBranch', placeholder: 'Tên nhánh (vd: Đơn hàng)' });
    const apiIn = inp(initScope === 'API' && initTargets ? initTargets.join(', ') : ([...S.sel].join(', ')),
      { class: 'inp mono', placeholder: 'Danh sách ID API, cách nhau bởi dấu phẩy (vd: 1, 2, 5)' });
    const applyEx = chk('Áp dụng cập nhật ngay cho các API đã ghi sẵn', true);
    const roleChks = roles.map((r) => [r, chk(r, true)]);
    const fBr = field('Nhánh áp dụng', branchIn, 'Áp dụng cho nhánh này và toàn bộ nhánh con bên trong.');
    const fApi = field('ID các API áp dụng', apiIn);
    const sync = () => {
      fBr.hidden = scope.value !== 'BRANCH';
      fApi.hidden = scope.value !== 'API';
    };
    scope.addEventListener('change', sync);
    sync();
    modalForm({
      title: 'Phạm vi bật / tắt vai trò (Toàn bộ · Nhánh · API)',
      okLabel: 'Áp dụng phạm vi',
      body: [
        el('div', { class: 'fgrid' }, field('Phạm vi', scope), field('Thao tác', actSel)),
        fBr, branchDatalist('dlScopeBranch'), fApi,
        el('div', { class: 'field' },
          el('div', { class: 'btns' },
            el('span', { class: 'flabel grow', text: 'Chọn vai trò áp dụng' }),
            btn('Chọn hết', () => roleChks.forEach(([, c]) => { c.input.checked = true; }), 'xs'),
            btn('Bỏ hết', () => roleChks.forEach(([, c]) => { c.input.checked = false; }), 'xs')),
          el('div', { class: 'btns' }, roleChks.map(([, c]) => c.box))),
        el('div', { class: 'field' }, applyEx.box)
      ],
      onOk: (setErr) => {
        const pickedRoles = roleChks.filter(([, c]) => c.input.checked).map(([r]) => r);
        if (!pickedRoles.length) { setErr('Chọn ít nhất 1 vai trò'); return false; }
        let targets = [];
        if (scope.value === 'BRANCH') {
          targets = splitList(branchIn.value);
          if (!targets.length) { setErr('Nhập tên nhánh áp dụng'); return false; }
        } else if (scope.value === 'API') {
          targets = splitList(apiIn.value).map((x) => Number(x.replace(/^#/, ''))).filter((n) => n > 0);
          if (!targets.length) { setErr('Nhập ít nhất 1 ID API hợp lệ'); return false; }
        }
        return submit('role-scope', {
          roles: pickedRoles,
          enable: actSel.value === '1',
          scope: scope.value,
          targets,
          applyExisting: applyEx.input.checked
        }, setErr);
      }
    });
  }

  async function openQuickRoleImport() {
    let m;
    try { m = await roleMeta(); } catch (e) { toast(e.message, true); return; }
    const name = inp('', { placeholder: 'Ví dụ: 02_Manager hoặc 03_UserB' });
    const tier = sel([['', 'Tự đoán theo tên / header']].concat(m.tiers.map((t) => [t.key, t.badge + ' ' + t.label])), '');
    const raw = ta('', { class: 'code-ed', rows: '8', placeholder: 'Dán bất kỳ thứ gì vào đây:\n• Raw HTTP Request copy từ Burp / DevTools\n• Lệnh Copy as cURL (curl ... -H "Authorization: ..." -b "...")\n• Chuỗi Cookie: session=abc; csrf=xyz\n• Chuỗi Bearer eyJ... hoặc token JWT trần\n• JSON đăng nhập {"access_token": "eyJ..."}' });
    const splitCk = chk('Tách lẻ từng biến Cookie thành COOKIE_SET (dễ bật/tắt/sửa từng cookie riêng)', true);
    const en = chk('Bật vai trò này ngay để Test quyền', true);
    const previewBox = el('div', { class: 'note' });
    let extracted = [];
    const doParse = async () => {
      if (!raw.value.trim()) { previewBox.textContent = ''; extracted = []; return; }
      try {
        const res = await post('role-parse', { text: raw.value, splitCookies: splitCk.input.checked });
        extracted = res.headers || [];
        previewBox.replaceChildren(res.ok
          ? el('div', null, tag(res.note, 'ok'),
            el('div', { class: 'rules note' }, extracted.map((h) => el('div', { class: 'mono rule-line' },
              el('span', { class: 'mut', text: h.mode + ' ' }), el('b', { text: h.name }), h.value ? ': ' + h.value : ''))))
          : el('span', { class: 'ferr', text: res.note }));
      } catch (e) { previewBox.textContent = e.message; }
    };
    splitCk.input.addEventListener('change', doParse);
    modalForm({
      title: 'Trích xuất nhanh Vai trò từ Request / cURL / Cookie / JWT',
      okLabel: 'Tạo vai trò',
      lg: true,
      enter: [name],
      body: [
        el('div', { class: 'fgrid' }, field('Tên vai trò mới', name), field('Nhóm quyền', tier)),
        field('Dán Request / cURL / Cookie / Token / JSON đăng nhập', raw),
        el('div', { class: 'btns' }, splitCk.box, en.box, btn('Xem kết quả tách thử', doParse, 'xs sub')),
        previewBox
      ],
      onOk: async (setErr) => {
        if (!name.value.trim()) { setErr('Nhập tên vai trò'); return false; }
        if (!raw.value.trim()) { setErr('Dán dữ liệu cần trích xuất'); return false; }
        const res = await post('role-parse', { text: raw.value, splitCookies: splitCk.input.checked });
        if (!res.ok || !(res.headers || []).length) { setErr(res.note || 'Không tách được header/cookie xác thực'); return false; }
        return submit('role-save', { index: -1, name: name.value.trim(), enabled: en.input.checked, tier: tier.value, headers: res.headers }, setErr);
      }
    });
  }

  async function openRole(r) {
    let m;
    try { m = await roleMeta(); } catch (e) { toast(e.message, true); return; }
    const name = inp(r ? r.name : '', { placeholder: 'Ví dụ: 01_Admin, 02_Manager, 03_UserA' });
    const tier = sel([['', 'Tự đoán theo tên / header']].concat(m.tiers.map((t) => [t.key, t.badge + ' ' + t.label])), r ? r.tierKey : '');
    const en = chk('Bật vai trò này khi Test quyền', r ? r.enabled : true);
    const rules = (r ? r.headers : []).map((h) => Object.assign({}, h));
    if (!rules.length) rules.push({ mode: 'REPLACE', name: 'Authorization', value: 'Bearer ' });
    const box = el('div');
    const modeOpts = m.modes.map((x) => [x.key, x.label]);
    const cleanRules = () => rules.filter((h) => String(h.name || '').trim()).map((h) => ({ mode: h.mode || 'REPLACE', name: h.name.trim(), value: h.value || '' }));
    const moveRule = (i, d) => {
      const j = i + d;
      if (j < 0 || j >= rules.length) return;
      const tmp = rules[i]; rules[i] = rules[j]; rules[j] = tmp;
      draw();
    };
    const draw = () => {
      box.replaceChildren(...(rules.length ? rules.map((h, i) => el('div', { class: 'rule-row' },
        sel(modeOpts, h.mode || 'REPLACE', { class: 'sel sm', 'aria-label': 'Kiểu luật', onchange: (e) => { h.mode = e.target.value; } }),
        inp(h.name, { class: 'inp sm mono', placeholder: 'Tên Header hoặc tên biến Cookie', 'aria-label': 'Tên header', oninput: (e) => { h.name = e.target.value; } }),
        inp(h.value, { class: 'inp sm mono', placeholder: h.mode === 'REMOVE' || h.mode === 'COOKIE_REMOVE' ? '(bỏ trống khi xóa)' : 'Giá trị đầy đủ (token, cookie...)', 'aria-label': 'Giá trị', oninput: (e) => { h.value = e.target.value; } }),
        el('div', { class: 'btns nowrap' },
          btn('↑', () => moveRule(i, -1), 'xs', null, { disabled: i === 0, title: 'Lên trên' }),
          btn('↓', () => moveRule(i, 1), 'xs', null, { disabled: i === rules.length - 1, title: 'Xuống dưới' }),
          btn('Bỏ', () => { rules.splice(i, 1); draw(); }, 'xs danger'))))
        : [el('p', { class: 'fhint', text: 'Chưa có luật nào. Thêm dòng hoặc dán Request bên trên để tự điền.' })]));
    };
    draw();
    const add = (mode, n, v) => { rules.push({ mode, name: n, value: v }); draw(); };

    // Inline smart credential extractor inside Role Editor
    const pasteTa = ta('', { class: 'code-ed', rows: '4', placeholder: 'Dán Request từ Burp / lệnh cURL / Cookie: a=1; b=2 / Bearer eyJ... / JSON {"access_token":"..."} để tự tách vào bảng dưới' });
    const pasteSplit = chk('Tách lẻ từng Cookie (COOKIE_SET)', true);
    const applyPaste = async (replaceAll) => {
      if (!pasteTa.value.trim()) { pasteTa.focus(); toast('Dán Request / cURL / Cookie / Token vào ô trước', true); return; }
      try {
        const res = await post('role-parse', { text: pasteTa.value, splitCookies: pasteSplit.input.checked });
        if (!res.ok || !(res.headers || []).length) { toast(res.note || 'Không tìm thấy header xác thực', true); return; }
        if (replaceAll) rules.length = 0;
        else if (rules.length === 1 && rules[0].name === 'Authorization' && rules[0].value.trim() === 'Bearer') rules.length = 0;
        for (const h of res.headers) rules.push(Object.assign({}, h));
        pasteTa.value = '';
        draw();
        toast(res.note);
      } catch (e) { toast(e.message, true); }
    };

    // Live dry-run preview against a captured API
    const previewOut = el('div');
    const apiList = (S.data.api || []).filter((x) => !x.hidden);
    const apiPick = sel([['-1', 'API mới nhất trong Workspace']].concat(apiList.slice(0, 80).map((a) => [String(a.id), '#' + a.id + ' ' + a.method + ' ' + a.path])), '-1', { class: 'sel sm' });
    const runPreview = async () => {
      try {
        const res = await post('role-preview', { id: Number(apiPick.value), headers: cleanRules() });
        if (!res.ok) { toast(res.note || 'Chưa có API để xem trước', true); return; }
        previewOut.replaceChildren(
          el('div', { class: 'fhint note', text: 'Áp thử lên API #' + res.id + ' (' + res.api + '):' }),
          el('div', { class: 'preview-split' },
            el('div', null, el('span', { class: 'flabel', text: 'Request gốc' }), el('pre', { class: 'code', text: splitHttp(res.before)[0] })),
            el('div', null, el('span', { class: 'flabel', text: 'Sau khi áp vai trò này' }), el('pre', { class: 'code', text: splitHttp(res.after)[0] }))));
      } catch (e) { toast(e.message, true); }
    };

    modalForm({ title: r ? ('Thiết lập vai trò: ' + r.name) : 'Thêm vai trò mới', okLabel: r ? 'Lưu vai trò' : 'Thêm vai trò', lg: true, enter: [name],
      body: [
        el('div', { class: 'fgrid' }, field('Tên vai trò (nên đánh số thứ tự 01_, 02_...)', name), field('Nhóm quyền', tier)),
        el('div', { class: 'field' }, en.box),
        details('role-import-inline', 'Trích xuất tự động từ Request / cURL / Cookie / JWT / JSON đăng nhập',
          el('div', { class: 'import-box' },
            pasteTa,
            el('div', { class: 'btns' }, pasteSplit.box,
              btn('Tách & Thay toàn bộ bảng dưới', () => applyPaste(true), 'xs pri'),
              btn('Tách & Gộp thêm vào bảng', () => applyPaste(false), 'xs sub')))),
        el('div', { class: 'toolbar' },
          el('h3', { class: 'grow', text: 'Luật Header & Cookie áp vào Request (' + rules.length + ')' }),
          el('div', { class: 'btns' },
            btn('Tách lẻ Cookie → COOKIE_SET', () => {
              const res = splitCookiesInRules(rules);
              if (!res.changed) { toast('Không có dòng Cookie nguyên chuỗi nào để tách', true); return; }
              rules.splice(0, rules.length, ...res.out);
              draw();
              toast('Đã tách lẻ từng biến Cookie (COOKIE_SET)');
            }, 'xs sub'),
            btn('Gộp COOKIE_SET → 1 Cookie', () => {
              const res = mergeCookieSetInRules(rules);
              if (!res.count) { toast('Không có dòng COOKIE_SET nào để gộp', true); return; }
              rules.splice(0, rules.length, ...res.out);
              draw();
              toast('Đã gộp ' + res.count + ' biến thành 1 dòng Cookie');
            }, 'xs'))),
        el('p', { class: 'fhint', text: 'REPLACE: ghi đè header · ADD: thêm dòng header · REMOVE: xóa sạch header · COOKIE_SET: đặt/sửa đúng 1 biến trong Cookie · COOKIE_REMOVE: xóa đúng 1 biến khỏi Cookie.' }),
        box,
        el('div', { class: 'btns note' },
          btn('+ Thêm dòng', () => add('REPLACE', '', ''), 'xs'),
          btn('+ Authorization Bearer', () => add('REPLACE', 'Authorization', 'Bearer '), 'xs'),
          btn('+ Cookie (nguyên chuỗi)', () => add('REPLACE', 'Cookie', ''), 'xs'),
          btn('+ 1 biến Cookie (COOKIE_SET)', () => add('COOKIE_SET', 'session_id', ''), 'xs'),
          btn('+ X-API-Key', () => add('REPLACE', 'X-API-Key', ''), 'xs'),
          btn('+ X-CSRF-Token', () => add('REPLACE', 'X-CSRF-Token', ''), 'xs'),
          btn('+ Bỏ đăng nhập (Xóa Auth & Cookie)', () => { add('REMOVE', 'Authorization', '[REMOVE]'); add('REMOVE', 'Cookie', '[REMOVE]'); }, 'xs')),
        el('div', { class: 'card pad note' },
          el('div', { class: 'btns' },
            el('b', { text: 'Xem trước Header sau khi áp vai trò:' }),
            apiPick,
            btn('Xem trước ngay', runPreview, 'xs sub')),
          previewOut)
      ],
      onOk: (setErr) => {
        if (!name.value.trim()) { setErr('Nhập tên vai trò'); return false; }
        return submit('role-save', { index: r ? r.index : -1, name: name.value.trim(), enabled: en.input.checked, tier: tier.value,
          headers: cleanRules() }, setErr);
      } });
  }

  function roleCtx(ev, r, total, acc) {
    openCtx(ev, 'Vai trò: ' + r.name, [
      { label: 'Sửa chi tiết vai trò...', run: () => openRole(r) },
      { label: r.enabled ? 'Tắt vai trò này' : 'Bật vai trò này', run: () => act('role-toggle', { index: r.index, enabled: !r.enabled }) },
      { label: 'Nhân bản thành vai trò mới', run: () => act('role-clone', { index: r.index }) },
      acc !== r.name ? { label: 'Đặt làm Tài khoản crawl', run: () => act('crawl-account', { role: r.name }) }
        : { label: 'Gỡ Tài khoản crawl (về Tự nhận diện)', run: () => act('crawl-account', { role: '' }) },
      '-',
      r.index > 0 ? { label: 'Chuyển lên trên (cột đứng trước)', run: () => act('role-move', { index: r.index, delta: -1 }) } : null,
      r.index < total - 1 ? { label: 'Chuyển xuống dưới (cột đứng sau)', run: () => act('role-move', { index: r.index, delta: 1 }) } : null,
      { label: 'Áp phạm vi theo Nhánh / API...', run: () => openRoleScopeModal('BRANCH', []) },
      '-',
      { label: 'Xóa vai trò...', danger: true, run: async () => {
        if (await confirmBox('Xóa vai trò ' + r.name + '?', 'Kết quả Test quyền của vai trò này trên các API sẽ bị bỏ.', 'Xóa vai trò', true)) act('role-delete', { index: r.index });
      } }
    ]);
  }

  function pageRoles(d) {
    const q = S.q;
    const all = d ? d.list : [];
    const list = all.filter((r) => has(q, r.name, r.tier, r.jwtWho, r.headers.map((h) => h.name + ' ' + h.value).join(' ')));
    const acc = d ? d.account : '';
    const branchRules = (d && d.branchRules) || [];
    const enabledCnt = all.filter((r) => r.enabled).length;
    const expiredCnt = all.filter((r) => r.jwtExpired).length;
    return page(
      head('Vai trò (Role Studio)',
        'Quản lý chi tiết từng tài khoản / quyền để Test phân quyền. Hỗ trợ tách lẻ từng biến Cookie, giải mã & cảnh báo hạn JWT, sắp thứ tự cột và bật/tắt riêng theo từng Nhánh hoặc API. Toàn bộ token / cookie hiển thị đầy đủ không che.',
        [btn('Trích xuất từ Request / cURL / Cookie', openQuickRoleImport, 'sub'),
          btn('+ Vai trò Khách', () => act('role-guest', {}, 'rguest'), 'sm', 'rguest'),
          btn('Phạm vi Nhánh / API', () => openRoleScopeModal('BRANCH', []), 'sm'),
          btn('+ Thêm vai trò', () => openRole(null), 'pri')]),
      el('div', { class: 'kpis' },
        kpi(fmt(all.length), 'Tổng vai trò', fmt(enabledCnt) + ' đang bật Test quyền'),
        kpi(acc || 'Tự nhận diện', 'Tài khoản crawl', 'Dùng làm mốc so sánh gốc'),
        kpi(fmt(expiredCnt), 'JWT hết hạn', expiredCnt ? 'Cần dán lại token mới' : 'Chưa có token hết hạn', null, expiredCnt > 0),
        kpi(fmt(branchRules.length), 'Luật riêng theo Nhánh', 'Bật/tắt vai trò theo từng cụm chức năng')),
      el('div', { class: 'card pad note' },
        el('div', { class: 'toolbar' },
          el('div', { class: 'grow' },
            field('Tài khoản đang dùng để duyệt Web (Tài khoản crawl)', sel([['', 'Tự nhận diện theo Header / Cookie']].concat(all.map((r) => [r.name, r.name])), acc, {
              onchange: (e) => { e.target.blur(); act('crawl-account', { role: e.target.value }); } }),
            'Request đi qua Burp Proxy được ghi nhận cho tài khoản này để đối chiếu với các vai trò khác.')),
          all.length ? el('div', { class: 'btns' },
            btn('Bật tất cả', () => act('role-bulk', { enabled: true }, 'rbulk1'), 'sm', 'rbulk1'),
            btn('Tắt tất cả', () => act('role-bulk', { enabled: false }, 'rbulk0'), 'sm', 'rbulk0')) : null)),
      table([{ t: 'Bật', c: 'nowrap' }, { t: 'Thứ tự', c: 'nowrap' }, 'Vai trò', 'Nhóm', 'Chi tiết Header / Cookie / JWT (hiển thị đầy đủ)', ''],
        list.map((r) => el('tr', { oncontextmenu: (ev) => roleCtx(ev, r, all.length, acc) },
          el('td', null, el('button', { type: 'button', class: 'pill' + (r.enabled ? ' on' : ''), role: 'switch', 'aria-checked': String(!!r.enabled), 'aria-label': (r.enabled ? 'Tắt ' : 'Bật ') + r.name,
            onclick: () => act('role-toggle', { index: r.index, enabled: !r.enabled }, 'role:' + r.index) }, el('span', { class: 'sw' }, el('span', { class: 'knob' })))),
          el('td', { class: 'nowrap' }, el('div', { class: 'ord-btns' },
            btn('▲', () => act('role-move', { index: r.index, delta: -1 }, 'rmv:' + r.index), 'xs', null, { disabled: r.index === 0, title: 'Đưa vai trò lên trước' }),
            btn('▼', () => act('role-move', { index: r.index, delta: 1 }, 'rmv:' + r.index), 'xs', null, { disabled: r.index === all.length - 1, title: 'Đưa vai trò xuống sau' }))),
          el('td', null,
            el('div', { class: 'btns' }, el('b', { text: r.name }),
              acc === r.name ? el('span', { class: 'badge t-in', text: 'Tài khoản crawl' }) : null),
            r.jwtWho ? el('div', { class: 'mono fhint', text: r.jwtWho }) : null),
          el('td', { class: 'nowrap' }, tag(r.badge + ' ' + r.tier, 'no')),
          el('td', { class: 'wrap' },
            el('div', { class: 'btns' },
              r.noAuth ? tag('Bỏ đăng nhập (Guest)', 'wa') : null,
              r.cookies ? tag(fmt(r.cookies) + ' cookie', 'in') : null,
              r.jwtTtl ? tag('JWT: ' + r.jwtTtl, r.jwtExpired ? 'ba' : 'ok') : null),
            r.headers.length ? el('div', { class: 'rules' }, r.headers.map((h) => el('div', { class: 'mono rule-line' },
              el('span', { class: 'mut', text: h.mode + ' ' }), el('b', { text: h.name }), h.value ? ': ' + h.value : ''))) : el('span', { class: 'mut', text: '-' }),
            r.jwt ? details('jwt:' + r.index, 'Giải mã chi tiết JWT', el('pre', { class: 'code', text: r.jwt })) : null),
          el('td', { class: 'nowrap' }, el('div', { class: 'btns' },
            btn('Sửa', () => openRole(r), 'xs sub'),
            btn('Nhân bản', () => act('role-clone', { index: r.index }, 'rcl:' + r.index), 'xs'),
            acc !== r.name ? btn('Đặt TK crawl', () => act('crawl-account', { role: r.name }), 'xs') : null,
            btn('Xóa', async () => { if (await confirmBox('Xóa vai trò ' + r.name + '?', 'Kết quả Test quyền của vai trò này trên các API sẽ bị bỏ.', 'Xóa vai trò', true)) act('role-delete', { index: r.index }); }, 'xs danger'))))),
        { empty: empty('Chưa có vai trò nào',
          'Dán thẳng 1 Request hoặc cURL từ Burp/DevTools để tự tách Token & Cookie, hoặc thêm vai trò Khách không đăng nhập chỉ với 1 cú bấm.',
          [btn('Trích xuất từ Request / cURL', openQuickRoleImport, 'pri'), btn('+ Vai trò Khách', () => act('role-guest', {}))]) }),
      branchRules.length ? el('div', { class: 'card pad' },
        el('div', { class: 'toolbar' },
          el('h2', { class: 'grow', text: 'Phạm vi vai trò riêng theo Nhánh (' + fmt(branchRules.length) + ')' }),
          btn('+ Chỉnh phạm vi theo Nhánh / API', () => openRoleScopeModal('BRANCH', []), 'xs sub')),
        el('div', { class: 'list' }, branchRules.map((br) => el('div', { class: 'li' },
          el('b', { class: 'mono', text: br.prefix }),
          el('div', { class: 'btns grow' }, Object.keys(br.roles || {}).map((rn) =>
            tag(rn + ': ' + (br.roles[rn] ? 'Bật' : 'Tắt'), br.roles[rn] ? 'ok' : 'no'))),
          btn('Sửa nhánh này', () => openRoleScopeModal('BRANCH', [br.prefix]), 'xs'))))) : null);
  }

  // ------------------------------------------------------------------------------------------ page: Chờ xử lý
  async function heldDo(h, what) {
    const key = 'held:' + h.id;
    if (S.busy.has(key)) return;
    const draft = S.heldDrafts[h.id];
    const body = { id: h.id, do: what };
    if (draft != null && draft !== h.request) body.request = draft;
    const r = await act('held', body, key);
    if (r && r.ok) delete S.heldDrafts[h.id];
  }
  async function heldAll(what, label) {
    if (await confirmBox(label + '?', 'Áp dụng cho mọi request đang chặn (bản gốc, không dùng bản bạn đang sửa).', label, what === 'cancel')) act('held', { do: what, all: true }, 'heldall');
  }
  async function pushDo(ids, yes) {
    if (!ids.length) return;
    await act('push', { ids, yes, remember: S.remember }, 'push');
  }
  function pageInbox(d) {
    const held = d ? d.held : [];
    const push = d ? d.push : [];
    const waiting = d ? d.waiting : [];
    const c = d ? d.counts : { missing: 0, unnamed: 0, bugs: 0 };
    const g = (S.sum && S.sum.gate) || {};
    const live = new Set(held.map((h) => String(h.id)));
    for (const k of Object.keys(S.heldDrafts)) if (!live.has(k)) delete S.heldDrafts[k];
    const heldCards = held.map((h) => {
      const busy = S.busy.has('held:' + h.id);
      const cut = String(h.request || '').includes('[... cắt bớt sau');
      const draft = S.heldDrafts[h.id];
      const edited = draft != null && draft !== h.request;
      const ed = el('textarea', { class: 'code-ed', spellcheck: 'false', rows: '9', readonly: cut, 'aria-label': 'Request đang chặn #' + h.id,
        'data-k': 'held-ed:' + h.id, 'data-sk': 'held-ed:' + h.id, oninput: (e) => { S.heldDrafts[h.id] = e.target.value; } });
      ed.value = draft != null ? draft : h.request;
      const b = (what, label, cls) => btn(label, () => heldDo(h, what), cls, null, { disabled: busy, 'data-k': 'h' + h.id + what });
      return el('div', { class: 'card held' },
        el('div', { class: 'row1' }, el('span', { class: 'mono mut num', text: '#' + h.id }), method(h.method), path(h.path),
          h.timedOut ? tag('Đã hết giờ chờ', 'wa') : null, edited ? tag('Đã sửa', 'in') : null),
        el('div', { class: 'why', text: [h.host, h.branch ? 'nhánh ' + h.branch : '', h.time ? 'lúc ' + h.time : ''].filter(Boolean).join(' · ') }),
        h.reason ? el('div', { class: 'why', text: 'Lý do chặn: ' + h.reason }) : null,
        h.timedOut ? el('div', { class: 'why', text: 'Trình duyệt đã bỏ kết nối; Cho qua sẽ gửi muộn.' }) : null,
        details('held:' + h.id, cut ? 'Xem request (quá dài, chỉ xem)' : 'Xem / sửa trực tiếp Raw Request trước khi cho qua', ed,
          el('div', { class: 'btns note' },
            btn('Định dạng JSON', () => { const p = prettyHttp(ed.value, '\r\n\r\n'); if (p) { S.heldDrafts[h.id] = p; render(); } else toast('Body không phải JSON', true); }, 'xs'),
            edited ? btn('Bỏ sửa', () => { delete S.heldDrafts[h.id]; render(); }, 'xs') : null,
            h.host ? btn('Luôn trả 200 giả cho endpoint này', () => act('gate-quick-rule', { host: h.host, path: h.path, method: h.method, effect: 'FAKE_200' }), 'xs') : null)),
        el('div', { class: 'btns' },
          b('pass', edited ? 'Cho qua (gửi bản đã sửa)' : 'Cho qua (gửi tới Server)', 'pri'),
          b('pass-quiet', 'Cho qua (ẩn Logger++)'),
          b('later', 'Để sau (trả 200 giả)'),
          b('cancel', 'Hủy request (Drop)', 'danger'),
          btn('Mở cửa sổ sửa lớn', () => openHeldModal(h), 'sm')));
    });
    const remember = chk('Nhớ cho API này (Đẩy luôn / Không đẩy API này)', S.remember, { onchange: (e) => { S.remember = e.target.checked; } });
    return page(
      head('Chờ xử lý & Dừng Request',
        'Bắt & dừng từng request trực tiếp trên Web (giữ tối đa ' + (d ? d.heldWait : 10) + ' phút). Bạn có thể sửa Raw Request rồi Cho qua, trả 200 giả để không tác động dữ liệu thật, hoặc Hủy request.',
        [btn(g.on ? 'Tắt Cổng chặn' : 'Bật Dừng POST/PUT/PATCH/DELETE',
          () => g.on ? act('gate-toggle', { on: false }) : act('gate-save', { on: true, scope: 'ALL_HOSTS', host: '', path: '', branch: '', methods: ['POST', 'PUT', 'PATCH', 'DELETE'], effect: 'ASK' }),
          g.on ? 'danger' : 'sub'),
        btn('Cấu hình Cổng chặn...', openGate, 'sm')]),
      el('div', { class: 'toolbar' }, el('h2', { class: 'grow', text: 'Đang dừng tại Proxy (' + held.length + ')' }),
        held.length > 1 ? el('div', { class: 'btns' }, btn('Cho qua tất cả', () => heldAll('pass', 'Cho qua tất cả'), 'sm', 'heldall'),
          btn('Hủy tất cả', () => heldAll('cancel', 'Hủy tất cả'), 'sm danger', 'heldall')) : null),
      held.length ? heldCards : el('div', { class: 'card' }, empty('Không có request nào đang dừng',
        'Bấm "Bật Dừng POST/PUT/PATCH/DELETE" (hoặc cấu hình Cổng chặn ở thanh trên) để mỗi request quan trọng đi vào đều dừng lại trên Web cho bạn sửa / cho qua / trả 200 giả.')),
      el('p', { class: 'note', text: 'Cho qua: gửi tới server qua Burp · Cho qua (ẩn Logger++): gửi riêng · Để sau (trả 200 giả): server không nhận gì, trình duyệt nhận 200 giả để đi tiếp · Hủy request: cắt kết nối.' }),
      el('div', { class: 'toolbar' }, el('h2', { class: 'grow', text: 'Chờ đẩy (' + push.length + ')' }),
        push.length ? el('div', { class: 'btns' }, remember.box, btn('Đẩy tất cả', () => pushDo(push.map((p) => p.id), true), 'sm pri', 'push'),
          btn('Bỏ qua tất cả', () => pushDo(push.map((p) => p.id), false), 'sm', 'push')) : null),
      push.length ? table(['API', { t: 'Status', c: 'nowrap' }, 'Lý do hỏi', { t: 'Lúc', c: 'nowrap' }, ''], push.map((p) => el('tr', null,
        el('td', { class: 'api' }, method(p.method), path(p.path)), el('td', { class: 'mono num', text: statusTxt(p.status) }),
        el('td', { class: 'mut', text: p.reason }), el('td', { class: 'mut nowrap', text: time(p.at) }),
        el('td', { class: 'nowrap' }, el('div', { class: 'btns' }, btn('Đẩy', () => pushDo([p.id], true), 'xs pri', 'push'), btn('Bỏ qua', () => pushDo([p.id], false), 'xs', 'push'))))),
      { sk: 't:push' }) : el('div', { class: 'card' }, empty('Không có gì chờ đẩy', 'Tự đẩy hỏi bạn khi API trùng hoặc không có trong Excel.')),
      el('div', { class: 'toolbar' }, el('h2', { class: 'grow', text: 'Chưa xếp nhánh (' + waiting.length + ')' }),
        waiting.length ? btn('Xác nhận tất cả', () => apiOp('confirm', waiting.filter((w) => !w.dup).map((w) => w.id)), 'sm sub', 'api:confirm') : null),
      table(['API', 'Nhánh đề xuất', { t: 'Status', c: 'nowrap' }, '', ''], waiting.map((w) => el('tr', { class: 'click', tabindex: '0',
        onclick: () => openApi(w.id), oncontextmenu: (ev) => apiCtx(ev, w) },
      el('td', { class: 'api' }, method(w.method), path(w.path)), el('td', { class: 'mut trunc', text: w.branch }),
      el('td', { class: 'mono num', text: statusTxt(w.status) }),
      el('td', null, tag(w.dup ? 'Trùng' : 'Mới', w.dup ? 'wa' : 'in')),
      el('td', { class: 'nowrap', onclick: (e) => e.stopPropagation() }, el('div', { class: 'btns' },
        w.dup ? btn('Giữ bản trùng', () => apiOp('keep-dup', [w.id]), 'xs sub') : btn('Xác nhận', () => apiOp('confirm', [w.id]), 'xs sub'),
        btn('Bỏ vào Path...', () => openAssignModal([w.id]), 'xs'), btn('Ẩn', () => apiOp('hide', [w.id]), 'xs'))))),
      { sk: 't:wait', empty: empty('Không có API chờ xếp nhánh', 'API mới sẽ hiện ở đây nếu Cài đặt bật "API mới cần xác nhận nhánh".') }),
      el('h2', { text: 'Việc khác' }),
      el('div', { class: 'card' },
        todo(c.missing, 'Thiếu trên server', 'API có ở đây mà round trên server chưa có', '#/server', 'Mở Server'),
        todo(c.unnamed, 'Chưa đặt tên', 'Dòng trên server có tên trống', '#/server', 'Mở Server'),
        todo(c.bugs, 'Lỗi đang mở', 'Lỗi đã ghi, chưa đóng', '#/loi', 'Mở Lỗi')));
  }

  // ------------------------------------------------------------------------------------------ page: Excel
  function openExcel() {
    let mode = 'paste';
    const tsv = ta('', { class: 'code-ed', rows: '10', placeholder: 'STT\tMethod\tPath\tVị trí\n1\tGET\t/api/v1/users\tMenu > Người dùng' });
    const name = inp('danh_sach_web.tsv');
    const fp = inp('', { placeholder: '/home/ban/Downloads/danh_sach_api.xlsx', class: 'inp mono' });
    const sheet = inp('0', { type: 'number', min: '0' });
    const pasteBox = el('div', null, field('Dán bảng từ Excel / Google Sheets', tsv, 'Copy cả dòng tiêu đề (cần cột PATH). Nhận tab hoặc dấu phẩy.'), field('Tên nguồn', name));
    const fileBox = el('div', { hidden: true }, field('Đường dẫn file trên máy chạy Burp', fp, '.xlsx, .csv, .tsv hoặc .txt'), field('Sheet số (bắt đầu từ 0)', sheet, 'Chỉ dùng cho .xlsx'));
    const seg = el('div', { class: 'chips' });
    const drawSeg = () => {
      seg.replaceChildren(...[['paste', 'Dán bảng'], ['file', 'Đường dẫn file']].map(([k, l]) => el('button', { type: 'button', class: 'chip' + (mode === k ? ' active' : ''),
        onclick: () => { mode = k; pasteBox.hidden = k !== 'paste'; fileBox.hidden = k !== 'file'; drawSeg(); } }, l)));
    };
    drawSeg();
    modalForm({ title: 'Nạp danh sách Excel', okLabel: 'Nạp danh sách', lg: true, enter: [fp, name],
      body: [seg, el('div', { class: 'note' }, pasteBox, fileBox)],
      onOk: (setErr) => {
        if (mode === 'paste') {
          if (!tsv.value.trim()) { setErr('Dán bảng danh sách API trước'); return false; }
          return submit('excel-load', { tsv: tsv.value, sourceName: name.value.trim() }, setErr);
        }
        if (!fp.value.trim()) { setErr('Nhập đường dẫn file'); return false; }
        return submit('excel-load', { filePath: fp.value.trim(), sheetIndex: Number(sheet.value) || 0 }, setErr);
      } });
  }
  function pageExcel(d) {
    const loadBtn = btn('Nạp danh sách Excel', openExcel, 'pri');
    if (d && !d.loaded) {
      return page(head('Excel', 'Danh sách API khách giao: xem dòng nào đã gặp khi crawl.'),
        el('div', { class: 'card tablewrap' }, empty('Chưa nạp danh sách', 'Dán bảng từ Excel / Google Sheets hoặc chọn file .xlsx / .csv trên máy chạy Burp.', loadBtn)));
    }
    const q = S.q;
    const rows = d ? d.rows : [];
    const covered = d ? d.covered : 0;
    const t = tabOf('xl', 'miss');
    const list = rows.filter((r) => t === 'all' || (t === 'miss' ? !r.found : r.found)).filter((r) => has(q, r.stt, r.method, r.path, r.position, r.branches));
    const p = pct(covered, rows.length);
    return page(
      head('Excel', ['File ', el('b', { text: d ? d.source : '' }), d && d.sheet ? ', sheet ' + d.sheet : ''],
        [btn('Nạp lại', openExcel, 'sub'), btn('Gỡ danh sách', async () => { if (await confirmBox('Gỡ danh sách Excel?', 'API đã ghi vẫn giữ nguyên, chỉ bỏ liên kết với các dòng Excel.', 'Gỡ danh sách', true)) act('excel-load', { clear: true }); }, 'danger')]),
      el('div', { class: 'kpis' },
        kpi(fmt(rows.length), 'Dòng trong file', null),
        kpi(fmt(covered), 'Đã gặp', p + '%'),
        kpi(fmt(rows.length - covered), 'Chưa gặp', 'Cần crawl thêm', null, rows.length - covered > 0),
        kpi(fmt(d ? d.notInExcel : 0), 'API ngoài Excel', 'Đã ghi mà file không có')),
      el('progress', { class: 'prog', value: p, max: '100', 'aria-label': 'Tỉ lệ đã gặp' }),
      tabs('xl', [['miss', 'Chưa gặp', rows.length - covered], ['hit', 'Đã gặp', covered], ['all', 'Tất cả', rows.length]], 'miss'),
      table([{ t: 'STT', c: 'nowrap' }, { t: 'Method', c: 'nowrap' }, 'Path', 'Vị trí', 'Trạng thái', 'API', 'Nhánh'],
        list.map((r) => el('tr', null, el('td', { class: 'num', text: r.stt }), el('td', null, method(r.method)),
          el('td', { class: 'wrap' }, path(r.path)), el('td', { class: 'mut', text: r.position }),
          el('td', null, tag(r.found ? 'Đã gặp' : 'Chưa gặp', r.found ? 'ok' : 'wa')),
          el('td', { class: 'nowrap' }, r.apis.map((id, i) => [i ? ', ' : '', el('a', { href: '#/api/' + id, text: '#' + id })])),
          el('td', { class: 'mut', text: r.branches }))),
        { empty: empty(t === 'miss' ? 'Đã gặp đủ mọi dòng' : 'Không có dòng nào', '') }));
  }

  // ------------------------------------------------------------------------------------------ page: Server
  function openServerCfg(d) {
    const ap = d.autoPushCfg || {};
    const ec = d.elasticCfg || {};
    const baseUrl = inp(d.address, { class: 'inp mono', placeholder: 'Địa chỉ server tracking' });
    const round = inp(d.round);
    const myUser = inp(d.myUser);
    const refreshMin = inp(d.refreshMin, { type: 'number', min: '0' });
    const proxy = inp(d.proxy, { class: 'inp mono', placeholder: '127.0.0.1:8080 (tuỳ chọn)' });
    const protect = chk('Bảo vệ round (không ghi đè dữ liệu round khác)', d.protect);
    const token = ta(d.token, { class: 'ta mono', rows: '3', placeholder: 'Token đăng nhập server tracking' });
    const eProto = sel([['https', 'https'], ['http', 'http']], ec.protocol || 'https');
    const eHost = inp(ec.host, { class: 'inp mono' });
    const ePort = inp(ec.port, { type: 'number', min: '1' });
    const eAuth = sel([['BASIC', 'Tài khoản + mật khẩu'], ['APIKEY', 'API key']], ec.auth || 'BASIC');
    const eUser = inp(ec.username);
    const eKeyId = inp(ec.apiKeyId, { class: 'inp mono' });
    const eSecret = inp(ec.secret, { class: 'inp mono', placeholder: 'Mật khẩu hoặc API key (hiển thị rõ)' });
    const eProxy = inp(ec.proxy, { class: 'inp mono' });
    const apOn = chk('Bật Tự đẩy', ap.enabled);
    const apScope = chk('Chỉ trong Burp Scope', ap.burp_scope_only);
    const apExcel = chk('Chỉ API có trong Excel', ap.excel_only);
    const apStatic = chk('Bỏ file tĩnh / OPTIONS / HEAD', ap.skip_static);
    const apCap = chk('Chỉ khi đang Ghi API', ap.only_when_capturing);
    const choice = [['ASK', 'Hỏi tôi'], ['PUSH', 'Luôn đẩy'], ['SKIP', 'Không đẩy']];
    const apNot = sel(choice, ap.not_in_excel || 'SKIP');
    const apDup = sel(choice, ap.duplicate || 'ASK');
    const apSt = sel([['OK_2XX', 'Chỉ 2xx'], ['OK_2XX_3XX', '2xx và 3xx'], ['ANY', 'Mọi status']], ap.status || 'OK_2XX');
    const apHosts = inp((ap.hosts || []).join(', '), { class: 'inp mono', placeholder: '*.example.vn, api.example.vn:8443' });
    const apEx = inp((ap.excludes || []).join(', '), { class: 'inp mono' });
    const apPaths = inp((ap.paths || []).join(', '), { class: 'inp mono', placeholder: '/api/*, /admin/**' });
    const apMethods = inp((ap.methods || []).join(', '), { class: 'inp mono', placeholder: 'Trống = mọi method' });
    modalForm({ title: 'Cấu hình Server & Tự đẩy', okLabel: 'Lưu cấu hình', lg: true,
      body: [
        el('h3', { text: 'Server tracking' }),
        el('div', { class: 'fgrid' }, field('Địa chỉ server', baseUrl), field('Round', round), field('Tên tôi trên server', myUser), field('Tự đọc lại sau (phút)', refreshMin, '0 = không tự đọc'), field('Proxy', proxy)),
        field('Token', token, 'Hiển thị đầy đủ, không che.'), el('div', { class: 'field' }, protect.box),
        el('h3', { text: 'Elastic (nơi Logger++ đẩy log)' }),
        el('div', { class: 'fgrid' }, field('Giao thức', eProto), field('Host', eHost), field('Port', ePort), field('Xác thực', eAuth), field('Tài khoản', eUser), field('API key id', eKeyId),
          field('Mật khẩu / API key', eSecret), field('Proxy', eProxy)),
        el('h3', { text: 'Tự đẩy' }),
        el('div', { class: 'btns' }, apOn.box, apScope.box, apExcel.box, apStatic.box, apCap.box),
        el('div', { class: 'fgrid note' }, field('API không có trong Excel', apNot), field('API trùng', apDup), field('Status được đẩy', apSt),
          field('Chỉ các host', apHosts), field('Trừ host / path', apEx), field('Chỉ path khớp', apPaths), field('Method', apMethods))],
      onOk: (setErr) => submit('server-config', {
        baseUrl: baseUrl.value.trim(), round: round.value.trim(), myUser: myUser.value.trim(), refreshMin: Number(refreshMin.value) || 0,
        protect: protect.input.checked, proxy: proxy.value.trim(), token: token.value.trim(),
        elastic: { protocol: eProto.value, host: eHost.value.trim(), port: Number(ePort.value) || 443, auth: eAuth.value, username: eUser.value.trim(),
          apiKeyId: eKeyId.value.trim(), proxy: eProxy.value.trim(), secret: eSecret.value },
        autoPush: { enabled: apOn.input.checked, burp_scope_only: apScope.input.checked, hosts: splitList(apHosts.value), excludes: splitList(apEx.value),
          paths: splitList(apPaths.value), excel_only: apExcel.input.checked, not_in_excel: apNot.value, status: apSt.value,
          methods: splitList(apMethods.value).map((m) => m.toUpperCase()), skip_static: apStatic.input.checked, duplicate: apDup.value,
          only_when_capturing: apCap.input.checked }
      }, setErr) });
  }
  function openPatch(it) {
    const name = inp(it.name);
    const note = ta(it.note, { rows: '3' });
    const owner = inp(it.owner);
    modalForm({ title: 'Sửa dòng trên server', okLabel: 'Ghi lên server', enter: [name, owner],
      body: [el('p', { class: 'note' }, method(it.method), ' ', el('span', { class: 'p', text: it.path })), field('Tên', name), field('Ghi chú', note), field('Người phụ trách', owner)],
      onOk: (setErr) => {
        const body = { itemId: it.id };
        if (name.value.trim() !== (it.name || '')) body.name = name.value.trim();
        if (note.value.trim() !== (it.note || '')) body.note = note.value.trim();
        if (owner.value.trim() !== (it.owner || '')) body.owner = owner.value.trim();
        if (Object.keys(body).length === 1) { setErr('Chưa thay đổi gì'); return false; }
        return submit('server-patch', body, setErr);
      } });
  }
  function pageServer(d) {
    const q = S.q;
    const t = tabOf('sv', 'todo');
    const c = d ? d.counts : { synced: 0, mismatch: 0, missing: 0, serverOnly: 0 };
    const items = (d ? d.items : []).filter((i) => has(q, i.method, i.path, i.name, i.status, i.user, i.owner, i.note));
    const todoRows = (d ? d.todo : []).filter((r) => has(q, r.method, r.path, r.branch));
    let body;
    if (t === 'todo') {
      body = table(['API', 'Nhánh', 'Server', 'Ghi chú'], todoRows.map((r) => el('tr', { class: 'click', tabindex: '0', onclick: () => openApi(r.id) },
        el('td', { class: 'api' }, method(r.method), path(r.path)), el('td', { class: 'mut trunc', text: r.branch }),
        el('td', null, badge(r.server)), el('td', { class: 'mut', text: r.note }))),
      { empty: empty('Không có gì cần xử lý', d && d.ready ? 'Mọi API đã có trên server.' : 'Cấu hình server rồi bấm "Đọc lại từ Server" để đối chiếu.') });
    } else {
      body = table(['API', 'Tên', 'Trạng thái', { t: 'Code', c: 'nowrap' }, 'Người', { t: 'Ở đây', c: 'nowrap' }, ''],
        items.map((i) => el('tr', null, el('td', { class: 'api' }, method(i.method), path(i.path)),
          el('td', null, i.name ? i.name : tag('Chưa đặt tên', 'wa'), i.note ? el('div', { class: 'fhint', text: i.note }) : null),
          el('td', null, i.vuln ? tag('Có lỗi', 'ri') : null, ' ', i.status),
          el('td', { class: 'mono num', text: i.code || '' }), el('td', { class: 'mut', text: i.owner || i.user }),
          el('td', null, i.api ? el('a', { href: '#/api/' + i.api, text: '#' + i.api }) : el('span', { class: 'mut', text: 'Chỉ trên server' })),
          el('td', null, btn('Sửa', () => openPatch(i), 'xs')))),
        { empty: empty('Chưa có dòng nào trên server', 'Bấm "Đọc lại từ Server" sau khi cấu hình.') });
    }
    return page(
      head('Server', d && d.ready ? ['Round ', el('b', { text: d.round }), ' · ', d.address, d.status ? ' · ' + d.status : ''] : 'Chưa cấu hình server tracking.',
        [btn('Đọc lại từ Server', () => act('server-fetch', {}, 'sfetch'), 'sub', 'sfetch'), d ? btn('Cấu hình Server & Tự đẩy', () => openServerCfg(d)) : null]),
      d && d.error ? el('div', { class: 'card pad note ferr', text: d.line }) : null,
      el('div', { class: 'kpis' },
        kpi(fmt(c.synced), 'Đã có', null), kpi(fmt(c.mismatch), 'Khác', 'Có trên server nhưng khác thông tin'),
        kpi(fmt(c.missing), 'Thiếu trên server', 'Chưa được tính', null, c.missing > 0), kpi(fmt(c.serverOnly), 'Chỉ trên server', 'Ở đây không có')),
      tabs('sv', [['todo', 'Cần xử lý', todoRows.length], ['items', 'Trên server', items.length]], 'todo'), body,
      el('p', { class: 'note', text: d ? d.autoPush : '' }));
  }

  // ------------------------------------------------------------------------------------------ page: Nhật ký
  function pageLog(d) {
    const q = S.q;
    const list = (d || []).filter((l) => has(q, l.text, l.time));
    return page(head('Nhật ký', '500 dòng mới nhất. Gõ vào ô lọc để tìm.'),
      table([{ t: 'Lúc', c: 'nowrap' }, 'Nội dung', { t: 'API', c: 'nowrap' }], list.map((l) => el('tr', null,
        el('td', { class: 'mono mut nowrap', text: l.time }), el('td', { class: 'wrap', text: l.text }),
        el('td', null, l.api ? el('a', { href: '#/api/' + l.api, text: '#' + l.api }) : null))),
      { empty: empty('Nhật ký trống', '') }));
  }

  // ------------------------------------------------------------------------------------------ page: Cài đặt
  const CFG = [
    ['Ghi API', [
      ['in_scope_only', 'Chỉ ghi request trong Burp Scope', 'b'],
      ['ignore_static', 'Bỏ qua file tĩnh', 'b'],
      ['static_ext', 'Đuôi file tĩnh', 's', 'Cách nhau bằng dấu phẩy'],
      ['api_regex_enabled', 'Chỉ ghi URL khớp Regex API', 'b'],
      ['api_regex', 'Regex API', 'rx', 'Cú pháp regex Java'],
      ['ignore_options_head', 'Bỏ qua OPTIONS / HEAD', 'b'],
      ['dedup', 'Gộp API trùng', 'b'],
      ['dedup_normalize_ids', 'Coi /users/1 và /users/2 là một API', 'b'],
      ['dedup_per_feature', 'Chỉ gộp trùng trong cùng nhánh', 'b']]],
    ['Xếp nhánh', [
      ['confirm_new_apis', 'API mới cần xác nhận nhánh', 'b'],
      ['restore_known_place', 'API đã biết tự về chỗ cũ', 'b'],
      ['dup_new_place', 'API cũ gặp ở nhánh mới: tạo bản trùng chờ xác nhận', 'b'],
      ['show_ghosts', 'Hiện API mờ đã gặp ở nhánh khác', 'b'],
      ['tree_accordion', 'Chỉ mở nhánh đang xem trên cây', 'b'],
      ['refresh_policy', 'API tải lại (GET sau POST / PUT / DELETE)', 'refreshPolicies'],
      ['auto_detect_refresh', 'Tự nhận diện API tải lại', 'b']]],
    ['Gửi & Test quyền', [
      ['auto_send', 'Tự gửi Test quyền khi ghi API', 'b'],
      ['auto_send_original', 'Tự gửi lại bằng tài khoản crawl', 'b'],
      ['auto_repeater', 'Tự đẩy API mới sang Repeater', 'b'],
      ['quiet_send', 'Gửi riêng (Logger / Logger++ không thấy)', 'b'],
      ['send_profile', 'Tốc độ gửi', 'sendProfiles'],
      ['send_delay_ms', 'Nghỉ giữa 2 request (ms)', 'n', 'Chỉ dùng khi Tốc độ = Tùy chỉnh'],
      ['send_jitter_pct', 'Dao động ngẫu nhiên (%)', 'n', 'Chỉ dùng khi Tốc độ = Tùy chỉnh'],
      ['host_concurrency', 'Request song song mỗi host', 'n', 'Chỉ dùng khi Tốc độ = Tùy chỉnh'],
      ['max_retries', 'Số lần thử lại', 'n'],
      ['threads', 'Số luồng gửi', 'n'],
      ['number_roles_in_tab', 'Đánh số vai trò trong tên tab Repeater', 'b'],
      ['include_feature_in_tab', 'Thêm tên nhánh vào tab Repeater', 'b']]],
    ['Chặn & giữ request', [
      ['held_wait_minutes', 'Giữ request đang chặn tối đa (phút)', 'n'],
      ['held_forward_via_proxy', 'Cho qua bằng cách trả lại Proxy', 'b'],
      ['gate_burp_scope', 'Cổng chặn: chỉ trong Burp Scope', 'b'],
      ['gate_hosts', 'Cổng chặn: chỉ các host', 's', 'Cách nhau bằng dấu phẩy'],
      ['gate_exclude', 'Cổng chặn: trừ host / path', 's'],
      ['gate_paths', 'Cổng chặn: chỉ path khớp mẫu', 's', 'Ví dụ /api/orders/*'],
      ['gate_excel_only', 'Cổng chặn: chỉ API có trong Excel', 'b'],
      ['action_mode', 'Bảo vệ API hành động (POST / PUT / DELETE)', 'actionModes'],
      ['lock_2xx_strategy', 'Khi đã có bằng chứng 200', 'lock2xx'],
      ['hold_action_at_proxy', 'Giữ API hành động tại Proxy', 'b']]],
    ['Excel & sao chép', [
      ['target_only', 'Chỉ ghi API có trong Excel', 'b'],
      ['target_use_position', 'Dùng cột Vị trí để xếp nhánh', 'b'],
      ['target_allow_prefix', 'Cho khớp theo tiền tố path', 'b'],
      ['target_ids_as_params', 'Coi ID trong path là tham số', 'b'],
      ['target_query_mode', 'So khớp query', 'queryModes'],
      ['copy_format', 'Mẫu sao chép', 's', '{stt} = số thứ tự, {path} = đường dẫn'],
      ['copy_stt_fallback', 'Khi dòng không có STT', 'copyFallbacks'],
      ['copy_counter', 'Bộ đếm hiện tại', 'n'],
      ['excel_position_copy_format', 'Sao chép kèm Vị trí Excel', 'b'],
      ['short_path_len', 'Độ dài path rút gọn', 'n']]]
  ];
  const same = (a, b) => String(a == null ? '' : a).toUpperCase() === String(b == null ? '' : b).toUpperCase();
  const diffKeys = (draft, base) => Object.keys(draft).filter((k) => k in base && !same(draft[k], base[k]));
  function regexError(src) {
    const s = String(src || '').replace(/^\(\?[imsux]+\)/, '');
    try { new RegExp(s); return ''; } catch (e) { return 'Regex chưa hợp lệ: ' + e.message; }
  }
  function pageSettings(d) {
    if (!d) return page(head('Cài đặt', 'Đang tải cài đặt...'));
    const baseKey = JSON.stringify(d.config);
    if (!S.draft || (S.draftBase !== baseKey && !diffKeys(S.draft, JSON.parse(S.draftBase || '{}')).length)) {
      S.draft = Object.assign({}, d.config);
      S.draftBase = baseKey;
    }
    const dr = S.draft;
    const dirty = diffKeys(dr, d.config);
    const control = ([k, label, type, hint]) => {
      const v = dr[k];
      if (type === 'b') {
        const c = chk(label, !!v, { onchange: (e) => { dr[k] = e.target.checked; render(); } });
        return el('div', { class: 'field' }, c.box, hint ? el('span', { class: 'fhint', text: hint }) : null);
      }
      if (type === 'n') {
        return field(label, inp(v, { type: 'number', 'data-k': 'cfg:' + k, oninput: (e) => { dr[k] = e.target.value === '' ? 0 : Number(e.target.value); }, onchange: () => render() }), hint);
      }
      if (type === 's' || type === 'rx') {
        const err = el('span', { class: 'ferr', text: type === 'rx' ? regexError(v) : '' });
        return el('div', { class: 'field' }, el('span', { class: 'flabel', text: label }),
          inp(v, { class: 'inp mono', 'data-k': 'cfg:' + k, oninput: (e) => { dr[k] = e.target.value; if (type === 'rx') err.textContent = regexError(e.target.value); }, onchange: () => render() }),
          hint ? el('span', { class: 'fhint', text: hint }) : null, err);
      }
      const opts = (d[type] || []).map((o) => [o.key, o.label]);
      const cur = (opts.find((o) => same(o[0], v)) || [v])[0];
      return field(label, sel(opts, cur, { onchange: (e) => { dr[k] = e.target.value; e.target.blur(); render(); } }), hint);
    };
    const save = async () => {
      const body = {};
      for (const k of dirty) body[k] = dr[k];
      const r = await act('config-save', body, 'cfgsave');
      if (r && r.ok) { S.draft = null; render(); }
    };
    return page(
      head('Cài đặt', ['Workspace ', el('b', { text: d.workspaceName }), d.workspacePath ? ' · ' + d.workspacePath : ''],
        [dirty.length ? el('span', { class: 'badge t-in', text: fmt(dirty.length) + ' thay đổi chưa lưu' }) : null,
          dirty.length ? btn('Hoàn tác', () => { S.draft = null; render(); }) : null,
          btn('Lưu cài đặt', save, 'pri', 'cfgsave', dirty.length ? null : { disabled: true }),
          btn('Khôi phục mặc định', async () => {
            if (await confirmBox('Khôi phục cài đặt mặc định?', 'Mọi tuỳ chọn (trừ Ghi API) về giá trị mặc định.', 'Khôi phục', true)) {
              const r = await act('config-save', { resetDefaults: true }, 'cfgreset');
              if (r && r.ok) { S.draft = null; render(); }
            }
          }, 'danger', 'cfgreset')]),
      el('div', { class: 'fgrid2' }, CFG.map(([title, items]) => el('div', { class: 'card pad' }, el('h2', { class: 'card-title', text: title }),
        items.map(control)))));
  }

  // ------------------------------------------------------------------------------------------ render & poll
  const RENDER = { 'tong-quan': pageHome, api: pageApis, 'temp-path': pageTempPath, nhanh: pageBranches, 'phan-quyen': pageMatrix,
    loi: pageBugs, 'vai-tro': pageRoles, 'cho-xu-ly': pageInbox, excel: pageExcel, server: pageServer, 'nhat-ky': pageLog, 'cai-dat': pageSettings };

  /** True while the user types in, or has text selected inside, #main: a poll must not wipe that. */
  function editing() {
    const main = $('#main');
    const a = document.activeElement;
    if (a && a !== main && main.contains(a)) {
      const t = a.tagName;
      if (t === 'TEXTAREA' || t === 'SELECT') return true;
      if (t === 'INPUT' && !/^(checkbox|radio|button|submit)$/i.test(a.type)) return true;
    }
    const s = window.getSelection ? window.getSelection() : null;
    return !!(s && !s.isCollapsed && s.anchorNode && main.contains(s.anchorNode));
  }
  function paint() {
    if (editing()) { S.pending = true; drawChrome(); return; }
    render();
  }
  function render() {
    S.pending = false;
    const main = $('#main');
    const a = document.activeElement;
    const focusKey = a && main.contains(a) && a.getAttribute ? a.getAttribute('data-k') : null;
    const scroll = {};
    main.querySelectorAll('[data-sk]').forEach((n) => { scroll[n.getAttribute('data-sk')] = [n.scrollTop, n.scrollLeft]; });
    const fn = RENDER[S.route] || pageHome;
    const out = [].concat(fn(S.data[S.route]));
    main.replaceChildren(...out);
    main.querySelectorAll('[data-sk]').forEach((n) => {
      const v = scroll[n.getAttribute('data-sk')];
      if (v) { n.scrollTop = v[0]; n.scrollLeft = v[1]; }
    });
    if (focusKey) {
      const again = main.querySelector('[data-k="' + CSS.escape(focusKey) + '"]');
      if (again) again.focus({ preventScroll: true });
    }
    drawChrome();
  }

  let timer = null;
  let loading = false;
  let again = false;
  async function refresh(force) {
    if (loading) { if (force) again = true; return; }
    loading = true;
    let changed = false;
    try {
      const sumText = await get('summary');
      if (sumText !== S.raw.summary) { S.raw.summary = sumText; S.sum = JSON.parse(sumText); changed = true; }
      const pg = S.route;
      const arg = S.arg;
      const what = DATA[pg];
      if (what) {
        const t = await get(what);
        if (t !== S.raw[pg]) {
          S.raw[pg] = t;
          S.data[pg] = JSON.parse(t);
          if (what === 'apis') S.data.api = S.data[pg];
          changed = true;
          if (pg === 'loi') S.bugMeta = null;
          if (pg === 'vai-tro') S.roleMeta = null;
        }
      }
      if ((pg === 'api' || pg === 'temp-path') && arg) {
        let t;
        try { t = await get('api', { id: arg }); } catch (e) {
          if (S.expired) throw e;
          t = JSON.stringify({ gone: true, error: e.message });
        }
        if (arg === S.arg && t !== S.detailRaw) { S.detailRaw = t; S.detail = JSON.parse(t); changed = true; }
      }
      if (S.lost) { S.lost = false; changed = true; }
    } catch (e) {
      if (!S.expired && !S.lost) { S.lost = true; changed = true; }
      if (S.expired) changed = true;
    }
    loading = false;
    if (changed || S.pending) paint(); else drawChrome();
    if (again) { again = false; refresh(false); }
  }
  function loop() {
    clearTimeout(timer);
    timer = setTimeout(async () => {
      if (!document.hidden && !S.expired) await refresh(false);
      loop();
    }, POLL_MS);
  }
  function route() {
    const h = location.hash.replace(/^#\/?/, '');
    const [id, arg] = h.split('/');
    const r = RENDER[id] ? id : 'tong-quan';
    const pageChanged = r !== S.route;
    S.route = r;
    const na = arg && /^\d+$/.test(arg) ? arg : null;
    if (na !== S.arg) { S.arg = na; S.detail = null; S.detailRaw = ''; }
    if (pageChanged) { window.scrollTo(0, 0); S.sel.clear(); S.lastChk = null; }
    closeCtx();
    closeMenu();
    render();
    refresh(true);
  }

  // ------------------------------------------------------------------------------------------ command palette (Ctrl+K)
  function paletteItems() {
    const s = S.sum || { branchesList: [], rolesList: [], gate: {}, queue: {} };
    const g = s.gate || {};
    const out = [];
    const cmd = (label, sub, run) => out.push({ sec: 'Lệnh', label, sub, run });
    cmd(s.capture ? 'Tắt Ghi API' : 'Bật Ghi API', 'Ghi API mới từ Proxy vào nhánh đang chọn', () => act('capture', { on: !s.capture }));
    cmd(s.tempPathMode ? 'Tắt chế độ Temp Path' : 'Bật hứng API vào Temp Path', 'API mới chảy vào Temp Path để bạn tự lựa bỏ vào Path', () => act('temp-mode', { on: !s.tempPathMode }));
    cmd('Ghi sẵn nút sắp bấm (vd: button "A")', 'Chỉ tạo nhánh khi bấm nút có API đi vào', () => openStageModal());
    cmd(s.autoSend ? 'Tắt Tự gửi' : 'Bật Tự gửi', 'Test quyền ngay khi ghi API', () => act('auto-send', { on: !s.autoSend }));
    cmd(g.on ? 'Tắt Cổng chặn' : 'Bật Dừng POST/PUT/PATCH/DELETE', g.sentence || 'Dừng request để sửa / cho qua trên Web',
      () => g.on ? act('gate-toggle', { on: false }) : act('gate-save', { on: true, scope: 'ALL_HOSTS', host: '', path: '', branch: '', methods: ['POST', 'PUT', 'PATCH', 'DELETE'], effect: 'ASK' }));
    cmd('Cấu hình Cổng chặn & Dừng request', 'Host, path, method, cách xử lý', openGate);
    cmd('Tạo nhánh mới', 'Tạo và ghi API vào nhánh mới', () => openCreateBranch());
    cmd('Đổi nhánh đang ghi', 'Đang ghi: ' + (s.branch || ''), openBranchPicker);
    cmd('Đổi tài khoản crawl', 'Đang dùng: ' + (s.account || ''), openAccount);
    cmd('Trích xuất Vai trò từ Request / cURL / Cookie', 'Tự tách Token & Cookie (COOKIE_SET)', openQuickRoleImport);
    cmd('Thêm vai trò Khách (Bỏ đăng nhập)', 'Tự xóa Authorization & Cookie khi gửi Test quyền', () => act('role-guest', {}));
    cmd('Phạm vi vai trò theo Nhánh / API', 'Bật / tắt vai trò cho từng cụm chức năng', () => openRoleScopeModal('BRANCH', []));
    cmd('Test quyền chưa chạy', 'Gửi mọi lượt vai trò chưa test', () => act('api-act', { op: 'replay-untested', ids: [] }));
    if (s.queue && s.queue.total) cmd('Hủy gửi', 'Hủy request đang chờ trong hàng gửi', () => act('queue-cancel', {}));
    cmd('Nạp danh sách Excel', 'Dán bảng hoặc chọn file .xlsx / .csv', openExcel);
    cmd('Đọc lại từ Server', 'Đối chiếu round hiện tại', () => act('server-fetch', {}));
    cmd('Thêm vai trò', 'Token / cookie cho Test quyền', () => openRole(null));
    cmd('Ghi lỗi mới', 'Ghi lỗi trên một API', () => openBug(null, null));
    cmd('Đổi giao diện sáng / tối', '', toggleTheme);
    for (const [group, items] of PAGES) for (const [id, name] of items) out.push({ sec: 'Trang', label: name, sub: group || 'Trang chính', run: () => { location.hash = '#/' + id; } });
    for (const b of s.branchesList || []) out.push({ sec: 'Nhánh', label: b, sub: b === s.branch ? 'Đang ghi' : 'Ghi API vào nhánh này', run: () => act('branch-select', { name: b }) });
    for (const r of s.rolesList || []) out.push({ sec: 'Vai trò', label: 'Crawl bằng ' + r, sub: 'Đặt làm tài khoản crawl', run: () => act('crawl-account', { role: r }) });
    for (const a of (S.data.api || S.palApis || []).filter((x) => !x.hidden)) {
      out.push({ sec: 'API', label: a.method + ' ' + a.path, sub: '#' + a.id + ' · ' + a.branch, run: () => openApi(a.id) });
    }
    return out;
  }
  function openPalette() {
    const root = $('#paletteRoot');
    if (!root.hidden) return;
    closeCtx();
    const input = el('input', { class: 'pal-in', type: 'text', placeholder: 'Gõ lệnh, trang, nhánh, vai trò hoặc API...', 'aria-label': 'Tìm lệnh', autocomplete: 'off', spellcheck: 'false' });
    const list = el('div', { class: 'pal-list', role: 'listbox' });
    let items = [];
    let idx = 0;
    const prevFocus = document.activeElement;
    const close = () => {
      root.hidden = true;
      root.replaceChildren();
      if (prevFocus && prevFocus.focus && document.body.contains(prevFocus)) prevFocus.focus({ preventScroll: true });
      if (S.pending) paint();
    };
    const run = (it) => { close(); if (it) it.run(); };
    const draw = () => {
      const q = low(input.value.trim());
      items = paletteItems().filter((it) => has(q, it.label, it.sub, it.sec)).slice(0, 60);
      idx = Math.max(0, Math.min(idx, items.length - 1));
      const kids = [];
      let sec = '';
      items.forEach((it, i) => {
        if (it.sec !== sec) { sec = it.sec; kids.push(el('div', { class: 'pal-sec', text: sec })); }
        kids.push(el('button', { type: 'button', class: 'pal-item' + (i === idx ? ' act' : ''), role: 'option', 'aria-selected': String(i === idx),
          onmousemove: () => { if (idx !== i) { idx = i; draw(); } }, onclick: () => run(it) },
        el('span', { class: 'trunc', text: it.label }), it.sub ? el('span', { class: 'sub', text: it.sub }) : null));
      });
      list.replaceChildren(...(kids.length ? kids : [el('div', { class: 'empty', text: 'Không có kết quả' })]));
      const act_ = list.querySelector('.pal-item.act');
      if (act_) act_.scrollIntoView({ block: 'nearest' });
    };
    input.addEventListener('input', () => { idx = 0; draw(); });
    input.addEventListener('keydown', (e) => {
      if (e.key === 'ArrowDown') { e.preventDefault(); idx = Math.min(items.length - 1, idx + 1); draw(); }
      else if (e.key === 'ArrowUp') { e.preventDefault(); idx = Math.max(0, idx - 1); draw(); }
      else if (e.key === 'Enter') { e.preventDefault(); run(items[idx]); }
      else if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); close(); }
    });
    root.replaceChildren(el('div', { class: 'pal', role: 'dialog', 'aria-modal': 'true', 'aria-label': 'Lệnh nhanh' },
      el('div', { class: 'pal-hd' }, icon(I.search, 16), input, el('kbd', { text: 'Esc' })), list));
    root.hidden = false;
    root.onmousedown = (e) => { if (e.target === root) close(); };
    draw();
    input.focus();
    if (!S.data.api && !S.palApis) {
      get('apis').then((t) => { S.palApis = JSON.parse(t); if (!root.hidden) draw(); }, () => {});
    }
  }

  // ------------------------------------------------------------------------------------------ chrome events
  function applyTheme(dark) { document.documentElement.classList.toggle('dark', dark); }
  function toggleTheme() {
    const dark = !document.documentElement.classList.contains('dark');
    applyTheme(dark);
    try { localStorage.setItem('wcrawl-theme', dark ? 'dark' : 'light'); } catch (e) { /* private window */ }
  }
  function savedTheme() {
    try { return localStorage.getItem('wcrawl-theme'); } catch (e) { return null; }
  }
  function closeMenu() {
    $('#side').classList.remove('open');
    $('#menuBtn').setAttribute('aria-expanded', 'false');
  }
  function init() {
    const st = savedTheme();
    applyTheme(st ? st === 'dark' : !!(window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches));
    $('#themeBtn').addEventListener('click', toggleTheme);
    $('#menuBtn').addEventListener('click', () => {
      const open = !$('#side').classList.contains('open');
      $('#side').classList.toggle('open', open);
      $('#menuBtn').setAttribute('aria-expanded', String(open));
    });
    $('#capBtn').addEventListener('click', () => { if (S.sum) act('capture', { on: !S.sum.capture }, 'cap'); });
    $('#autoBtn').addEventListener('click', () => { if (S.sum) act('auto-send', { on: !S.sum.autoSend }, 'auto'); });
    $('#tempBtn').addEventListener('click', () => { if (S.sum) act('temp-mode', { on: !S.sum.tempPathMode }, 'tmode'); });
    $('#tempBtn').addEventListener('contextmenu', (ev) => {
      const s = S.sum || {};
      openCtx(ev, 'Temp Path (Vùng hứng API tạm)', [
        { label: s.tempPathMode ? 'Tắt hứng API vào Temp Path' : 'Bật hứng API vào Temp Path', run: () => act('temp-mode', { on: !s.tempPathMode }, 'tmode') },
        { label: 'Mở trang Temp Path để lựa bỏ vào Path', sub: fmt(s.tempPathCount || 0), run: () => { location.hash = '#/temp-path'; } }
      ]);
    });
    $('#stageBtn').addEventListener('click', () => {
      S.stageOpen = !S.stageOpen;
      drawChrome();
      if (S.stageOpen) { const n = $('#stageNameIn'); if (n) n.focus(); }
    });
    $('#stageBtn').addEventListener('contextmenu', (ev) => openCtx(ev, 'Nút sắp bấm (button "A")', [
      { label: 'Ghi sẵn một hoặc nhiều nút sắp bấm...', run: () => openStageModal() },
      ((S.sum && S.sum.armed) ? { label: 'Tắt chế độ đang chờ bấm', run: () => act('stage-arm', { id: '' }) } : null),
      { label: 'Dọn các nút đã xuất hiện', run: () => act('stage-delete', { clearHit: true }) }
    ]));
    $('#gateBtn').addEventListener('click', openGate);
    $('#gateBtn').addEventListener('contextmenu', gateCtx);
    $('#branchBtn').addEventListener('click', openBranchPicker);
    $('#branchBtn').addEventListener('contextmenu', (ev) => {
      const cur = (S.sum && S.sum.branch) || 'Toppage';
      openCtx(ev, 'Nhánh hiện tại: ' + cur, [
        { label: 'Đổi nhánh đang ghi API...', run: openBranchPicker },
        { label: 'Ghi sẵn nút sắp bấm dưới "' + cur + '"...', run: () => openStageModal(cur) },
        { label: 'Tạo nhánh con dưới "' + cur + '"...', run: () => openCreateBranch(cur + ' > ') },
        { label: 'Xem API trong "' + cur + '"', run: () => { S.bf = cur; S.tab.api = 'all'; location.hash = '#/api'; } },
        { label: 'Mở quản lý Nhánh', run: () => { location.hash = '#/nhanh'; } }
      ]);
    });
    $('#accBtn').addEventListener('click', openAccount);
    $('#sideCmdBtn').addEventListener('click', openPalette);
    $('#nav').addEventListener('click', (e) => { if (e.target.closest && e.target.closest('a')) closeMenu(); });
    const q = $('#q');
    q.addEventListener('input', () => { S.q = q.value.trim().toLowerCase(); render(); });
    document.addEventListener('keydown', (e) => {
      const typing = /^(INPUT|TEXTAREA|SELECT)$/.test((document.activeElement || {}).tagName || '');
      if ((e.ctrlKey || e.metaKey) && (e.key === 'k' || e.key === 'K')) { e.preventDefault(); openPalette(); return; }
      if (e.key === '/' && !typing && $('#modalRoot').hidden && $('#paletteRoot').hidden && $('#ctxRoot').hidden) { e.preventDefault(); q.focus(); q.select(); return; }
      if (e.key === 'Escape') {
        if (closeCtx()) return;
        if (modalCloser) { modalCloser(); return; }
        if ($('#side').classList.contains('open')) { closeMenu(); return; }
        if (document.activeElement === q && q.value) { q.value = ''; S.q = ''; render(); return; }
        if ((S.route === 'api' || S.route === 'temp-path') && S.arg && !typing) location.hash = '#/' + S.route;
      }
    });
    window.addEventListener('blur', closeCtx);
    $('#main').addEventListener('focusout', () => { setTimeout(() => { if (S.pending && !editing()) render(); }, 0); });
    document.addEventListener('selectionchange', () => { if (S.pending && !editing() && $('#modalRoot').hidden) render(); });
    document.addEventListener('visibilitychange', () => { if (!document.hidden) refresh(true); });
    window.addEventListener('hashchange', route);
    route();
    loop();
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init); else init();
})();
