const B = process.env.BASE || 'http://127.0.0.1:19383';
const j = async (r) => { const t = await r.text(); try { return JSON.parse(t) } catch { return t } };
const assert = (cond, msg) => { console.log((cond ? 'PASS ' : 'FAIL ') + msg); if (!cond) process.exitCode = 1; };
(async () => {
  const health = await j(await fetch(B + '/api/health'));
  assert(health.code === 0 && health.data.app === 'tanbo-account', 'health');
  const page = await fetch(B + '/');
  const html = await page.text();
  assert(page.status === 200 && html.includes('团播账号管理系统'), 'index page');
  const css = await fetch(B + '/assets/app.css');
  assert(css.status === 200 && (await css.text()).includes('.table-wrap'), 'css asset');
  const js = await fetch(B + '/assets/app.js');
  assert(js.status === 200 && (await js.text()).includes('openHandover'), 'js asset');

  const bad = await j(await fetch(B + '/api/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username: 'admin', password: 'wrong' }) }));
  assert(bad.code === 1001, 'wrong password rejected');

  const login = await j(await fetch(B + '/api/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username: 'admin', password: 'admin123' }) }));
  assert(login.code === 0 && !!login.data.token, 'login admin');
  const h = { Authorization: 'Bearer ' + login.data.token, 'Content-Type': 'application/json' };

  const noAuth = await fetch(B + '/api/accounts');
  assert(noAuth.status === 401, 'auth required');

  const teams = await j(await fetch(B + '/api/teams', { headers: h }));
  assert(Array.isArray(teams.data), 'teams list');

  const created = await j(await fetch(B + '/api/accounts', { method: 'POST', headers: h, body: JSON.stringify({ cardNo: '15099998888', ownerName: '张三', source: '营业厅', location: 'A区-1号', realName: '张三', douyinName: '测试号', uid: '700000001', douyinId: 'tb_test', guild: '星火公会', status: 'using', team: '一组', host: '小张', remark: '最终测试' }) }));
  assert(created.code === 0 && created.data.id, 'create account');
  const id = created.data.id;
  assert(created.data.team === '一组', 'team saved');
  const teams2 = await j(await fetch(B + '/api/teams', { headers: h }));
  assert(teams2.data.includes('一组'), 'team auto-registered');

  const dup = await fetch(B + '/api/accounts', { method: 'POST', headers: h, body: JSON.stringify({ cardNo: '15099998888', ownerName: '李四' }) });
  assert(dup.status === 400, 'duplicate card rejected');

  const list = await j(await fetch(B + '/api/accounts?page=1&pageSize=10', { headers: h }));
  assert(list.code === 0 && list.data.total === 1 && list.data.list[0].ownerName === '张三', 'list + utf8');

  const meta = await j(await fetch(B + '/api/meta', { headers: h }));
  assert(meta.data.statuses.length === 8 && meta.data.hosts.includes('小张'), 'meta statuses/hosts');

  const ho = await j(await fetch(B + '/api/handovers', { method: 'POST', headers: h, body: JSON.stringify({ ids: [id], toTeam: '二组', toHost: '小李', remark: '转二组' }) }));
  assert(ho.code === 0 && ho.data.updated === 1, 'handover');

  const hoNone = await j(await fetch(B + '/api/handovers', { method: 'POST', headers: h, body: JSON.stringify({ ids: [id], toTeam: '__none__', toHost: '__none__', remark: '收回' }) }));
  assert(hoNone.code === 0, 'handover clear');
  const after = await j(await fetch(B + '/api/accounts/' + id, { headers: h }));
  assert(after.data.team === '' && after.data.host === '', 'team/host cleared');

  const logs = await j(await fetch(B + '/api/logs?pageSize=20', { headers: h }));
  assert(logs.data.total >= 3 && logs.data.list[0].type === 'handover', 'logs');

  const clogs = await j(await fetch(B + '/api/logs?type=create', { headers: h }));
  assert(clogs.data.total >= 1 && clogs.data.list[0].detail.includes('张三'), 'create logs filter');

  // 注销倒计时：改为待注销，默认/指定小时数 -> 生成截止时间
  const baseAcc = (await j(await fetch(B + '/api/accounts/' + id, { headers: h }))).data;
  const dereg = await j(await fetch(B + '/api/accounts/' + id, {
    method: 'PUT', headers: h,
    body: JSON.stringify({ ...baseAcc, status: 'wait_del', deregisterHours: 100 }),
  }));
  const remainH = (new Date(dereg.data.deregisterDeadline) - Date.now()) / 3600000;
  assert(dereg.code === 0 && dereg.data.deregisterHours === 100 && remainH > 99 && remainH <= 100, 'deregister countdown (100h)');

  const inList = await j(await fetch(B + '/api/accounts?statusIn=wait_del,deleted&sort=deregister', { headers: h }));
  assert(inList.data.list.some((a) => a.id === id), 'statusIn filter');

  const back = await j(await fetch(B + '/api/accounts/' + id, {
    method: 'PUT', headers: h, body: JSON.stringify({ ...baseAcc, status: 'using', deregisterHours: 0 }),
  }));
  assert(back.data.deregisterHours === 0 && back.data.deregisterDeadline === '', 'clear countdown when status changes');

  // 备份 / 恢复
  const bk = await j(await fetch(B + '/api/backup/create', { method: 'POST', headers: h }));
  assert(bk.code === 0 && bk.data.name && bk.data.backups.length >= 1, 'backup create');
  const bkList = await j(await fetch(B + '/api/backups', { headers: h }));
  assert(Array.isArray(bkList.data) && bkList.data.some((b) => b.name === bk.data.name), 'backup list');
  const exp = await fetch(B + '/api/backup/export', { headers: h });
  const expText = await exp.text();
  assert(exp.status === 200 && JSON.parse(expText).users.length > 0, 'backup export');
  const rs = await j(await fetch(B + '/api/backups/' + encodeURIComponent(bk.data.name) + '/restore', { method: 'POST', headers: h }));
  assert(rs.code === 0 && rs.data.relogin === true, 'backup restore');

  const xlsx = await fetch(B + '/api/export?type=accounts', { headers: h });
  const buf = new Uint8Array(await xlsx.arrayBuffer());
  const isZip = buf[0] === 0x50 && buf[1] === 0x4b;
  assert(xlsx.status === 200 && isZip && buf.length > 2000, 'xlsx export (zip magic, ' + buf.length + ' bytes)');

  const csv = await fetch(B + '/api/export?format=csv', { headers: h });
  const csvBuf = new Uint8Array(await csv.arrayBuffer());
  assert(csvBuf[0] === 0xef && csvBuf[1] === 0xbb && csvBuf[2] === 0xbf, 'csv has utf-8 BOM');

  const user = await j(await fetch(B + '/api/users', { method: 'POST', headers: h, body: JSON.stringify({ username: 'op1', name: '操作员一号', password: 'op1pass', role: 'operator' }) }));
  assert(user.code === 0 && user.data.role === 'operator', 'create operator');
  const opLogin = await j(await fetch(B + '/api/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username: 'op1', password: 'op1pass' }) }));
  const opH = { Authorization: 'Bearer ' + opLogin.data.token, 'Content-Type': 'application/json' };
  const forbidden = await fetch(B + '/api/users', { headers: opH });
  assert(forbidden.status === 403, 'operator cannot manage users');
  const opCanList = await j(await fetch(B + '/api/accounts', { headers: opH }));
  assert(opCanList.code === 0, 'operator can list accounts');

  const pw = await j(await fetch(B + '/api/auth/password', { method: 'POST', headers: opH, body: JSON.stringify({ oldPassword: 'op1pass', newPassword: 'newpass123' }) }));
  assert(pw.code === 0, 'change password');

  const del = await j(await fetch(B + '/api/accounts/' + id, { method: 'DELETE', headers: h }));
  assert(del.code === 0, 'delete account');

  console.log('done');
})();
