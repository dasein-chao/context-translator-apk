// GitHub 私有仓库直连备份的端到端模拟（mock api.github.com + 本地 8123）
// 覆盖：设置里填 Token 测试连接 / 输入自动提交 latest.json / 新设备自动恢复 / 版本冲突 409 合并重推 / 坏 Token 401 / Token 不泄漏进快照
const { chromium } = require('playwright');
const PAGE_URL = 'http://127.0.0.1:8123/index.html';
const SHOTS = 'C:/Users/lenovo/WorkBuddy/2026-12-15-18-53-31/context-translator/sim';
const results = [];
function check(n, ok, d) { results.push((ok ? 'PASS ' : 'FAIL ') + n + (d ? ' :: ' + d : '')); }

const CLOUD_STUB = `window.WorkBuddyCloud = { createWorkBuddyCloud: function(){ return {
  llm: { models: { list: async function(){ return [{id:'deepseek-v4-pro', name:'DeepSeek V4 Pro'}]; } } },
  database: { from: function(){ return { select: function(){ return { eq: function(){ return Promise.resolve({ data: [], error: null }); } }; },
    upsert: function(){ return Promise.resolve({ error: null }); } }; } }
}; } };`;

// 假的 GitHub 仓库状态（跨 context 共享）
const gh = { file: null, puts: [], conflicts: 0, gets: 0 };
function ghHandle(route) {
  const req = route.request();
  const u = new URL(req.url());
  const p = u.pathname;
  const auth = req.headers()['authorization'] || '';
  if (!/^Bearer tok_/.test(auth)) return route.fulfill({ status: 401, contentType: 'application/json', body: JSON.stringify({ message: 'Bad credentials' }) });
  if (/^\/repos\/[^/]+\/[^/]+$/.test(p)) {
    return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ full_name: 'dasein-chao/context-translator-data', private: true, permissions: { admin: false, push: true, pull: true } }) });
  }
  if (p.endsWith('/contents/latest.json')) {
    if (req.method() === 'GET') {
      gh.gets++;
      if (!gh.file) return route.fulfill({ status: 404, contentType: 'application/json', body: '{"message":"Not Found"}' });
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ content: gh.file.content, encoding: 'base64', sha: gh.file.sha }) });
    }
    if (req.method() === 'PUT') {
      const body = JSON.parse(req.postData() || '{}');
      if (gh.file && body.sha !== gh.file.sha) { gh.conflicts++; return route.fulfill({ status: 409, contentType: 'application/json', body: '{"message":"latest.json does not match sha"}' }); }
      gh.file = { content: body.content, sha: 'sha' + (gh.puts.length + 1) };
      gh.puts.push(body);
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ content: { sha: gh.file.sha } }) });
    }
  }
  return route.fulfill({ status: 404, contentType: 'application/json', body: '{"message":"Not Found"}' });
}
function decodeRepo() { return JSON.parse(Buffer.from(gh.file.content, 'base64').toString('utf8')); }

(async () => {
  const browser = await chromium.launch({ headless: true, executablePath: 'C:/Program Files/Google/Chrome/Application/chrome.exe' });
  async function newPage(init) {
    const ctx = await browser.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true });
    if (init) await ctx.addInitScript(init);
    const page = await ctx.newPage();
    const errs = [];
    page.on('pageerror', e => errs.push(e.message));
    await page.route('**/index.global.js', r => r.fulfill({ status: 200, contentType: 'application/javascript', body: CLOUD_STUB }));
    await page.route('https://api.github.com/**', ghHandle);
    return { ctx, page, errs };
  }
  const tagOf = p => p.evaluate(() => ({ t: document.getElementById('syncTag').textContent, c: document.getElementById('syncTag').className }));
  const seedSettings = (extra) => 'localStorage.setItem("ct_settings", JSON.stringify(Object.assign({mode:"keyless",ghRepo:"dasein-chao/context-translator-data"},' + JSON.stringify(extra) + ')));';

  // ---------- G1 填 Token → 保存并测试 → 切到 GitHub 备份 ----------
  {
    const { ctx, page, errs } = await newPage(null);
    await page.goto(PAGE_URL, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(1200);
    await page.tap('#settingsBtn');
    await page.waitForTimeout(300);
    await page.fill('#ghToken', 'tok_abc123');
    await page.tap('#ghSaveBtn');
    await page.waitForTimeout(1800);
    const st = await page.evaluate(() => ({ s: document.getElementById('ghStatus').textContent, cls: document.getElementById('ghStatus').className, tok: JSON.parse(localStorage.getItem('ct_settings')).ghToken }));
    const tag = await tagOf(page);
    check('G1 测试连接成功并提示', /✓ 已连接/.test(st.s) && /ok/.test(st.cls), st.s);
    check('G1b 状态条切到 GitHub 备份', /GitHub 备份已就绪|已同步 GitHub|已存 GitHub/.test(tag.t), tag.t);
    check('G1c Token 存在本机设置里', st.tok === 'tok_abc123');
    check('G1d 无页面报错', errs.length === 0, errs.join(' | '));
    await page.screenshot({ path: SHOTS + '/40_gh_connected.png' });
    await ctx.close();
  }

  // ---------- G2 输入 → 自动 PUT 到 latest.json，且 Token 不泄漏 ----------
  {
    const { ctx, page, errs } = await newPage(seedSettings({ ghToken: 'tok_abc123' }));
    await page.goto(PAGE_URL, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(1500);
    await page.fill('#context', 'hey there, how was your day?');
    await page.fill('#intent', '打个招呼');
    await page.waitForTimeout(2600);
    const tag = await tagOf(page);
    const d = gh.file ? decodeRepo() : null;
    check('G2 输入后自动提交 GitHub', !!d && d.data.inputs.context === 'hey there, how was your day?' && d.data.inputs.intent === '打个招呼', d ? JSON.stringify(d.data.inputs) : 'no file');
    check('G2b 状态条显示已存 GitHub', /已存 GitHub 私有仓库/.test(tag.t) && /ok/.test(tag.c), tag.t);
    check('G2c Token 没进快照', !JSON.stringify(d).includes('tok_abc123'));
    check('G2d 无页面报错', errs.length === 0, errs.join(' | '));
    await page.screenshot({ path: SHOTS + '/41_gh_saved.png' });
    await ctx.close();
  }

  // ---------- G3 新设备 → 自动从仓库恢复 ----------
  {
    const putsBefore = gh.puts.length;
    const { ctx, page, errs } = await newPage(seedSettings({ ghToken: 'tok_abc123' }));
    await page.goto(PAGE_URL, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(1800);
    const st = await page.evaluate(() => ({ c: document.getElementById('context').value, i: document.getElementById('intent').value }));
    const tag = await tagOf(page);
    check('G3 新设备从 GitHub 恢复输入', st.c === 'hey there, how was your day?' && st.i === '打个招呼', JSON.stringify(st));
    check('G3b 状态显示已从 GitHub 恢复', /已从 GitHub 恢复/.test(tag.t), tag.t);
    check('G3c 恢复后不重复提交', gh.puts.length === putsBefore, 'puts=' + gh.puts.length);
    check('G3d 无页面报错', errs.length === 0, errs.join(' | '));
    await ctx.close();
  }

  // ---------- G4 冲突：另一台设备先推了（sha 变了）→ 本机推送 409 → 合并重推，两边都在 ----------
  {
    const { ctx, page, errs } = await newPage(seedSettings({ ghToken: 'tok_abc123' }));
    await page.goto(PAGE_URL, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(1600);
    // 模拟「另一台设备」在仓库里新增了一个对象 Ate
    const cur = decodeRepo();
    cur.data.people = [{ name: 'Ate', address: '', notes: '云端那台的背景', history: [], favs: [] }];
    cur.data.current = 'Ate';
    cur.savedAt = Date.now() + 4000;
    const b64 = Buffer.from(JSON.stringify(cur), 'utf8').toString('base64');
    gh.file = { content: b64, sha: 'sha-other-device' };
    const confBefore = gh.conflicts;
    // 本机再改输入 → 用旧 sha 推 → 409 → 合并重推
    await page.fill('#intent', '本机刚改的意图');
    await page.waitForTimeout(3500);
    const tag = await tagOf(page);
    const d = decodeRepo();
    check('G4 遇到版本冲突能自动重试成功', gh.conflicts > confBefore && /已存 GitHub/.test(tag.t), 'conflicts+' + (gh.conflicts - confBefore) + ' tag=' + tag.t);
    check('G4b 重推后两边数据都在(远端 Ate + 本机新意图)', d.data.people.some(p => p.name === 'Ate') && d.data.inputs.intent === '本机刚改的意图', JSON.stringify({ people: d.data.people.map(p => p.name), intent: d.data.inputs.intent }));
    check('G4c 页面也显示了合并后的对象', await page.evaluate(() => Array.from(document.querySelectorAll('#personBar .chip')).map(x => x.textContent).indexOf('Ate') >= 0));
    check('G4d 无页面报错', errs.length === 0, errs.join(' | '));
    await ctx.close();
  }

  // ---------- G5 坏 Token → 明确 401 提示，数据仍在本机 ----------
  {
    const init = 'localStorage.setItem("ct_settings", JSON.stringify({mode:"keyless",ghRepo:"dasein-chao/context-translator-data",ghToken:"bad_token"}));localStorage.setItem("ct_inputs", JSON.stringify({intent:"本机内容别丢"}));localStorage.setItem("ct_people", JSON.stringify([{name:"小明",address:"",notes:"",history:[],favs:[]}]));';
    const { ctx, page, errs } = await newPage(init);
    await page.goto(PAGE_URL, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(1800);
    const tag = await tagOf(page);
    const c = await page.evaluate(() => document.getElementById('context').value + '|' + document.getElementById('intent').value);
    check('G5 坏 Token 给出 401 人话提示', /备份没连上/.test(tag.t) && /401/.test(tag.t) && /bad/.test(tag.c), tag.t);
    check('G5b 本机数据仍在', await page.evaluate(() => JSON.parse(localStorage.getItem('ct_inputs')).intent === '本机内容别丢'));
    check('G5c 无页面报错', errs.length === 0, errs.join(' | '));
    await ctx.close();
  }

  console.log(results.join('\n'));
  console.log('SUMMARY: ' + results.filter(r => r.startsWith('PASS')).length + '/' + results.length + ' PASS');
  await browser.close();
})();
