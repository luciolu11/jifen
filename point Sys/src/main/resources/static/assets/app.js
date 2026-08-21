const API = '/api';
let token = localStorage.getItem('token') || null;
let currentUser = null;
let authMode = 'login';

/* ---------- 通用工具 ---------- */
function $(sel) { return document.querySelector(sel); }
function $all(sel) { return Array.from(document.querySelectorAll(sel)); }

function toast(msg, type = '') {
    const el = $('#toast');
    el.textContent = msg;
    el.className = 'toast ' + type;
    el.hidden = false;
    clearTimeout(el._t);
    el._t = setTimeout(() => { el.hidden = true; }, 2600);
}

async function api(path, { method = 'GET', body } = {}) {
    const headers = { 'Content-Type': 'application/json' };
    if (token) headers['Authorization'] = 'Bearer ' + token;
    const res = await fetch(API + path, {
        method,
        headers,
        body: body ? JSON.stringify(body) : undefined
    });
    let json;
    try { json = await res.json(); } catch (e) { json = null; }
    if (!res.ok || (json && json.success === false)) {
        const message = (json && json.message) || ('请求失败 (' + res.status + ')');
        if (res.status === 401) { logout(); }
        throw new Error(message);
    }
    return json ? json.data : null;
}

function fmtTime(iso) {
    if (!iso) return '-';
    const d = new Date(iso);
    return d.toLocaleString('zh-CN', { hour12: false });
}

const TX_LABELS = {
    EARN_ACTIVITY: '活动获取', TRANSFER_IN: '转账收入', TRANSFER_OUT: '转账支出',
    SHOP_REDEEM: '商城兑换', ADMIN_ADJUST: '管理员调整', EXPIRE: '到期作废'
};
const CYCLE_LABELS = { ONCE: '仅一次', DAILY: '每日', UNLIMITED: '不限' };
const TYPE_LABELS = { SIGN_IN: '签到', TASK: '任务', EVENT: '活动' };

/* ---------- 认证 ---------- */
function showAuth() {
    $('#view-auth').hidden = false;
    hideAllViews(['view-auth']);
    $('#tabs').hidden = true;
    $('#userBox').hidden = true;
}

function hideAllViews(except = []) {
    $all('.view').forEach(v => { if (!except.includes(v.id)) v.hidden = true; });
}

$all('.auth-tab').forEach(btn => btn.addEventListener('click', () => {
    authMode = btn.dataset.mode;
    $all('.auth-tab').forEach(b => b.classList.toggle('active', b === btn));
    $('#nicknameField').hidden = authMode !== 'register';
    $('#authSubmit').textContent = authMode === 'register' ? '注册' : '登录';
}));

$('#authSubmit').addEventListener('click', async () => {
    const username = $('#authUsername').value.trim();
    const password = $('#authPassword').value;
    if (!username || !password) { toast('请输入用户名和密码', 'error'); return; }
    try {
        const path = authMode === 'register' ? '/auth/register' : '/auth/login';
        const body = authMode === 'register'
            ? { username, password, nickname: $('#authNickname').value.trim() }
            : { username, password };
        const data = await api(path, { method: 'POST', body });
        token = data.token;
        localStorage.setItem('token', token);
        toast(authMode === 'register' ? '注册成功' : '登录成功', 'success');
        await afterLogin();
    } catch (e) { toast(e.message, 'error'); }
});

$('#logoutBtn').addEventListener('click', logout);
function logout() {
    token = null; currentUser = null;
    localStorage.removeItem('token');
    showAuth();
}

async function afterLogin() {
    currentUser = await api('/auth/me');
    $('#tabs').hidden = false;
    $('#userBox').hidden = false;
    $('#usernameLabel').textContent = currentUser.nickname || currentUser.username;
    $('#balancePill').textContent = currentUser.balance + ' 积分';
    const isAdmin = currentUser.role === 'ADMIN';
    $all('.admin-only').forEach(el => el.hidden = !isAdmin);
    switchView('activities');
}

async function refreshBalance() {
    try {
        const acc = await api('/account');
        $('#balancePill').textContent = acc.balance + ' 积分';
        if (currentUser) currentUser.balance = acc.balance;
    } catch (e) { /* ignore */ }
}

/* ---------- 视图切换 ---------- */
$all('.tab').forEach(tab => tab.addEventListener('click', () => switchView(tab.dataset.view)));

function switchView(view) {
    $all('.tab').forEach(t => t.classList.toggle('active', t.dataset.view === view));
    hideAllViews();
    $('#view-' + view).hidden = false;
    if (view === 'activities') loadActivities();
    else if (view === 'shop') loadShop();
    else if (view === 'history') loadHistory();
    else if (view === 'admin') loadAdmin();
}

/* ---------- 获取积分 ---------- */
async function loadActivities() {
    const grid = $('#activityGrid');
    grid.innerHTML = '加载中...';
    try {
        const list = await api('/activities');
        grid.innerHTML = '';
        if (!list.length) { grid.innerHTML = '<p class="hint">暂无活动</p>'; return; }
        list.forEach(a => {
            const div = document.createElement('div');
            div.className = 'item-card';
            div.innerHTML = `
                <div class="meta">
                    <span class="title">${a.name}</span>
                    <span class="badge">${TYPE_LABELS[a.type] || a.type}</span>
                </div>
                <div class="desc">${a.description || ''}</div>
                <div class="meta">
                    <span class="reward">+${a.rewardPoints}</span>
                    <span class="badge gray">${CYCLE_LABELS[a.rewardCycle] || a.rewardCycle}</span>
                </div>`;
            const btn = document.createElement('button');
            btn.className = 'btn primary block';
            btn.textContent = a.claimable ? '立即领取' : '已领取';
            btn.disabled = !a.claimable;
            btn.addEventListener('click', () => claimActivity(a.code));
            div.appendChild(btn);
            grid.appendChild(div);
        });
    } catch (e) { grid.innerHTML = ''; toast(e.message, 'error'); }
}

async function claimActivity(code) {
    try {
        const r = await api('/activities/' + code + '/claim', { method: 'POST' });
        toast('领取成功 +' + r.awardedPoints, 'success');
        await refreshBalance();
        loadActivities();
    } catch (e) { toast(e.message, 'error'); }
}

/* ---------- 积分商城 ---------- */
async function loadShop() {
    const grid = $('#productGrid');
    grid.innerHTML = '加载中...';
    try {
        const list = await api('/shop/products');
        grid.innerHTML = '';
        list.forEach(p => {
            const div = document.createElement('div');
            div.className = 'item-card';
            div.innerHTML = `
                <div class="title">${p.name}</div>
                <div class="desc">${p.description || ''}</div>
                <div class="meta">
                    <span class="reward">${p.price} 积分</span>
                    <span class="stock">库存 ${p.stock}</span>
                </div>`;
            const btn = document.createElement('button');
            btn.className = 'btn primary block';
            btn.textContent = p.stock > 0 ? '兑换' : '已售罄';
            btn.disabled = p.stock <= 0;
            btn.addEventListener('click', () => redeem(p.id));
            div.appendChild(btn);
            grid.appendChild(div);
        });
        loadOrders();
    } catch (e) { grid.innerHTML = ''; toast(e.message, 'error'); }
}

async function redeem(productId) {
    try {
        const r = await api('/shop/redeem', { method: 'POST', body: { productId, quantity: 1 } });
        toast('兑换成功，消耗 ' + r.totalPoints + ' 积分', 'success');
        await refreshBalance();
        loadShop();
    } catch (e) { toast(e.message, 'error'); }
}

async function loadOrders() {
    const tbody = $('#ordersTable tbody');
    try {
        const page = await api('/shop/orders?page=0&size=10');
        tbody.innerHTML = '';
        (page.content || []).forEach(o => {
            const tr = document.createElement('tr');
            tr.innerHTML = `<td>${fmtTime(o.createdAt)}</td><td>${o.productName}</td><td>${o.quantity}</td><td>${o.totalPoints}</td>`;
            tbody.appendChild(tr);
        });
        if (!tbody.children.length) tbody.innerHTML = '<tr><td colspan="4" class="hint">暂无订单</td></tr>';
    } catch (e) { /* ignore */ }
}

/* ---------- 转账 ---------- */
$('#transferBtn').addEventListener('click', async () => {
    const toUsername = $('#transferTo').value.trim();
    const amount = parseInt($('#transferAmount').value, 10);
    const note = $('#transferNote').value.trim();
    if (!toUsername || !amount || amount <= 0) { toast('请填写收款人和有效金额', 'error'); return; }
    try {
        const r = await api('/transfers', { method: 'POST', body: { toUsername, amount, note } });
        toast('转账成功，余额 ' + r.balanceAfter, 'success');
        $('#transferTo').value = ''; $('#transferAmount').value = ''; $('#transferNote').value = '';
        await refreshBalance();
    } catch (e) { toast(e.message, 'error'); }
});

/* ---------- 流水 ---------- */
async function loadHistory() {
    loadBuckets();
    const tbody = $('#txTable tbody');
    tbody.innerHTML = '';
    try {
        const page = await api('/account/transactions?page=0&size=30');
        (page.content || []).forEach(t => {
            const tr = document.createElement('tr');
            const cls = t.amount >= 0 ? 'amount-pos' : 'amount-neg';
            const sign = t.amount >= 0 ? '+' : '';
            tr.innerHTML = `<td>${fmtTime(t.createdAt)}</td><td>${TX_LABELS[t.type] || t.type}</td>
                <td class="${cls}">${sign}${t.amount}</td><td>${t.balanceAfter}</td><td>${t.description || ''}</td>`;
            tbody.appendChild(tr);
        });
        if (!tbody.children.length) tbody.innerHTML = '<tr><td colspan="5" class="hint">暂无流水</td></tr>';
    } catch (e) { toast(e.message, 'error'); }
}

async function loadBuckets() {
    const grid = $('#bucketGrid');
    grid.innerHTML = '';
    try {
        const buckets = await api('/account/buckets');
        if (!buckets.length) { grid.innerHTML = '<p class="hint">暂无有效积分桶</p>'; return; }
        buckets.forEach(b => {
            const expDate = new Date(b.expireAt);
            const days = Math.max(0, Math.ceil((expDate - new Date()) / 86400000));
            const div = document.createElement('div');
            div.className = 'item-card';
            div.innerHTML = `
                <div class="meta">
                    <span class="title">${b.bucketDate}</span>
                    <span class="badge ${days <= 7 ? '' : 'gray'}">剩 ${days} 天过期</span>
                </div>
                <div class="meta">
                    <span class="reward">${b.remainingAmount}</span>
                    <span class="stock">获取 ${b.earnedAmount}</span>
                </div>
                <div class="stock">过期时间：${expDate.toLocaleDateString('zh-CN')}</div>`;
            grid.appendChild(div);
        });
    } catch (e) { /* ignore */ }
}

/* ---------- 管理后台 ---------- */
$all('.subtab').forEach(st => st.addEventListener('click', () => {
    $all('.subtab').forEach(s => s.classList.toggle('active', s === st));
    $all('.admin-panel').forEach(p => p.hidden = true);
    $('#admin-' + st.dataset.sub).hidden = false;
    loadAdmin();
}));

function activeSub() {
    const el = $all('.subtab').find(s => s.classList.contains('active'));
    return el ? el.dataset.sub : 'users';
}

async function loadAdmin() {
    const sub = activeSub();
    if (sub === 'users') loadAdminUsers();
    else if (sub === 'activities') loadAdminActivities();
    else if (sub === 'products') loadAdminProducts();
}

async function loadAdminUsers() {
    const tbody = $('#adminUsersTable tbody');
    tbody.innerHTML = '';
    try {
        const users = await api('/admin/users');
        users.forEach(u => {
            const tr = document.createElement('tr');
            tr.innerHTML = `<td>${u.userId}</td><td>${u.username}</td><td>${u.role}</td>
                <td>${u.enabled ? '正常' : '禁用'}</td><td>${u.balance}</td>`;
            const td = document.createElement('td');
            const adjBtn = document.createElement('button');
            adjBtn.className = 'btn small primary';
            adjBtn.textContent = '调整积分';
            adjBtn.addEventListener('click', () => openAdjustModal(u));
            const toggleBtn = document.createElement('button');
            toggleBtn.className = 'btn small ghost';
            toggleBtn.textContent = u.enabled ? '禁用' : '启用';
            toggleBtn.style.marginLeft = '6px';
            toggleBtn.addEventListener('click', () => toggleUser(u.userId, !u.enabled));
            td.appendChild(adjBtn); td.appendChild(toggleBtn);
            tr.appendChild(td);
            tbody.appendChild(tr);
        });
    } catch (e) { toast(e.message, 'error'); }
}

async function toggleUser(userId, enabled) {
    try {
        await api('/admin/users/' + userId + '/enabled?enabled=' + enabled, { method: 'PUT' });
        toast('操作成功', 'success');
        loadAdminUsers();
    } catch (e) { toast(e.message, 'error'); }
}

async function loadAdminActivities() {
    const tbody = $('#adminActivitiesTable tbody');
    tbody.innerHTML = '';
    try {
        const list = await api('/admin/activities');
        list.forEach(a => {
            const tr = document.createElement('tr');
            tr.innerHTML = `<td>${a.code}</td><td>${a.name}</td><td>${a.type}</td>
                <td>${a.rewardCycle}</td><td>${a.rewardPoints}</td><td>${a.active ? '是' : '否'}</td>`;
            const td = document.createElement('td');
            td.appendChild(mkBtn('编辑', 'small primary', () => openActivityModal(a)));
            td.appendChild(mkBtn('删除', 'small danger', () => delItem('/admin/activities/' + a.id, loadAdminActivities), '6px'));
            tr.appendChild(td);
            tbody.appendChild(tr);
        });
    } catch (e) { toast(e.message, 'error'); }
}

async function loadAdminProducts() {
    const tbody = $('#adminProductsTable tbody');
    tbody.innerHTML = '';
    try {
        const list = await api('/admin/products');
        list.forEach(p => {
            const tr = document.createElement('tr');
            tr.innerHTML = `<td>${p.name}</td><td>${p.price}</td><td>${p.stock}</td><td>${p.active ? '是' : '否'}</td>`;
            const td = document.createElement('td');
            td.appendChild(mkBtn('编辑', 'small primary', () => openProductModal(p)));
            td.appendChild(mkBtn('删除', 'small danger', () => delItem('/admin/products/' + p.id, loadAdminProducts), '6px'));
            tr.appendChild(td);
            tbody.appendChild(tr);
        });
    } catch (e) { toast(e.message, 'error'); }
}

function mkBtn(text, cls, onClick, marginLeft) {
    const b = document.createElement('button');
    b.className = 'btn ' + cls;
    b.textContent = text;
    if (marginLeft) b.style.marginLeft = marginLeft;
    b.addEventListener('click', onClick);
    return b;
}

async function delItem(path, reload) {
    if (!confirm('确认删除？')) return;
    try { await api(path, { method: 'DELETE' }); toast('已删除', 'success'); reload(); }
    catch (e) { toast(e.message, 'error'); }
}

$('#newActivityBtn').addEventListener('click', () => openActivityModal(null));
$('#newProductBtn').addEventListener('click', () => openProductModal(null));

/* ---------- 弹窗 ---------- */
function openModal(html) {
    const mask = document.createElement('div');
    mask.className = 'modal-mask';
    mask.innerHTML = `<div class="modal">${html}</div>`;
    mask.addEventListener('click', e => { if (e.target === mask) mask.remove(); });
    document.body.appendChild(mask);
    return mask;
}

function openAdjustModal(u) {
    // 每次打开生成一个幂等键：本次调整无论点几次「确认」都只生效一次
    const requestId = (crypto.randomUUID ? crypto.randomUUID()
        : 'adj-' + Date.now() + '-' + Math.random().toString(16).slice(2));
    const mask = openModal(`
        <h3>调整积分 - ${u.username}</h3>
        <div class="field"><label>调整数量（正数增加 / 负数扣减）</label><input id="m-delta" type="number" value="100"/></div>
        <div class="field"><label>原因</label><input id="m-reason" type="text" placeholder="调整原因"/></div>
        <div class="modal-actions">
            <button class="btn ghost" id="m-cancel">取消</button>
            <button class="btn primary" id="m-save">确认</button>
        </div>`);
    mask.querySelector('#m-cancel').addEventListener('click', () => mask.remove());
    const saveBtn = mask.querySelector('#m-save');
    saveBtn.addEventListener('click', async () => {
        const delta = parseInt(mask.querySelector('#m-delta').value, 10);
        const reason = mask.querySelector('#m-reason').value.trim();
        if (!delta) { toast('请输入非零数量', 'error'); return; }
        saveBtn.disabled = true;
        try {
            await api('/admin/points/adjust', { method: 'POST', body: { userId: u.userId, delta, reason, requestId } });
            toast('调整成功', 'success'); mask.remove(); loadAdminUsers();
        } catch (e) { toast(e.message, 'error'); saveBtn.disabled = false; }
    });
}

function openActivityModal(a) {
    const isEdit = !!a;
    const mask = openModal(`
        <h3>${isEdit ? '编辑活动' : '新增活动'}</h3>
        <div class="field"><label>编码</label><input id="a-code" value="${a ? a.code : ''}" ${isEdit ? '' : ''}/></div>
        <div class="field"><label>名称</label><input id="a-name" value="${a ? a.name : ''}"/></div>
        <div class="field"><label>描述</label><input id="a-desc" value="${a ? (a.description || '') : ''}"/></div>
        <div class="field"><label>类型</label><select id="a-type">
            <option value="SIGN_IN">签到</option><option value="TASK">任务</option><option value="EVENT">活动</option>
        </select></div>
        <div class="field"><label>领取周期</label><select id="a-cycle">
            <option value="DAILY">每日</option><option value="ONCE">仅一次</option><option value="UNLIMITED">不限</option>
        </select></div>
        <div class="field"><label>奖励积分</label><input id="a-points" type="number" value="${a ? a.rewardPoints : 10}"/></div>
        <div class="field"><label>是否启用</label><select id="a-active"><option value="true">启用</option><option value="false">停用</option></select></div>
        <div class="modal-actions">
            <button class="btn ghost" id="a-cancel">取消</button>
            <button class="btn primary" id="a-save">保存</button>
        </div>`);
    if (a) {
        mask.querySelector('#a-type').value = a.type;
        mask.querySelector('#a-cycle').value = a.rewardCycle;
        mask.querySelector('#a-active').value = String(a.active);
    }
    mask.querySelector('#a-cancel').addEventListener('click', () => mask.remove());
    mask.querySelector('#a-save').addEventListener('click', async () => {
        const body = {
            code: mask.querySelector('#a-code').value.trim(),
            name: mask.querySelector('#a-name').value.trim(),
            description: mask.querySelector('#a-desc').value.trim(),
            type: mask.querySelector('#a-type').value,
            rewardCycle: mask.querySelector('#a-cycle').value,
            rewardPoints: parseInt(mask.querySelector('#a-points').value, 10),
            active: mask.querySelector('#a-active').value === 'true'
        };
        try {
            if (isEdit) await api('/admin/activities/' + a.id, { method: 'PUT', body });
            else await api('/admin/activities', { method: 'POST', body });
            toast('保存成功', 'success'); mask.remove(); loadAdminActivities();
        } catch (e) { toast(e.message, 'error'); }
    });
}

function openProductModal(p) {
    const isEdit = !!p;
    const mask = openModal(`
        <h3>${isEdit ? '编辑商品' : '新增商品'}</h3>
        <div class="field"><label>名称</label><input id="p-name" value="${p ? p.name : ''}"/></div>
        <div class="field"><label>描述</label><input id="p-desc" value="${p ? (p.description || '') : ''}"/></div>
        <div class="field"><label>价格（积分）</label><input id="p-price" type="number" value="${p ? p.price : 100}"/></div>
        <div class="field"><label>库存</label><input id="p-stock" type="number" value="${p ? p.stock : 10}"/></div>
        <div class="field"><label>是否上架</label><select id="p-active"><option value="true">上架</option><option value="false">下架</option></select></div>
        <div class="modal-actions">
            <button class="btn ghost" id="p-cancel">取消</button>
            <button class="btn primary" id="p-save">保存</button>
        </div>`);
    if (p) mask.querySelector('#p-active').value = String(p.active);
    mask.querySelector('#p-cancel').addEventListener('click', () => mask.remove());
    mask.querySelector('#p-save').addEventListener('click', async () => {
        const body = {
            name: mask.querySelector('#p-name').value.trim(),
            description: mask.querySelector('#p-desc').value.trim(),
            price: parseInt(mask.querySelector('#p-price').value, 10),
            stock: parseInt(mask.querySelector('#p-stock').value, 10),
            active: mask.querySelector('#p-active').value === 'true'
        };
        try {
            if (isEdit) await api('/admin/products/' + p.id, { method: 'PUT', body });
            else await api('/admin/products', { method: 'POST', body });
            toast('保存成功', 'success'); mask.remove(); loadAdminProducts();
        } catch (e) { toast(e.message, 'error'); }
    });
}

/* ---------- 启动 ---------- */
(async function init() {
    if (token) {
        try { await afterLogin(); return; }
        catch (e) { logout(); }
    }
    showAuth();
})();
