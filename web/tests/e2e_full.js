const { chromium } = require('playwright');
const fs = require('fs');
const URL = 'http://127.0.0.1:8123/index.html?sharecode=CNR3EMSLA3';
const SHOTS = 'C:/Users/lenovo/WorkBuddy/2026-12-15-18-53-31/context-translator/e2e';
const results = [];
function check(name, pass, detail) { results.push((pass ? 'PASS ' : 'FAIL ') + name + (detail ? ' :: ' + detail : '')); console.log((pass ? 'PASS ' : 'FAIL ') + name + (detail ? ' :: ' + detail : '')); }
const sleep = ms => new Promise(r => setTimeout(r, ms));

(async () => {
  const browser = await chromium.launch({ headless: true, executablePath: 'C:/Program Files/Google/Chrome/Application/chrome.exe' });
  const ctx = await browser.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true });
  const page = await ctx.newPage();
  const pageErrs = [];
  page.on('pageerror', e => pageErrs.push(e.message));
  // 禁止任何云端数据读写（保护真实 ct_backup）
  await page.route('**/.cloud/database/**', r => r.fulfill({ status: 200, contentType: 'application/json', body: '[]' }));
  page.on('dialog', async d => { await d.accept(d.message().includes('背景') ? '普通同学，语言交换搭子，在备考' : 'Lina'); });

  function readState() {
    return page.evaluate(() => {
      const txt = sel => { const e = document.querySelector(sel); return e ? e.innerText.trim() : ''; };
      return {
        status: txt('#status'), err: txt('#errBox'), toast: txt('#toast'),
        refineStatus: txt('#refineStatus'),
        blocks: Array.from(document.querySelectorAll('#result .block')).map(b => b.innerText.trim().slice(0, 160)),
        replies: Array.from(document.querySelectorAll('#result .reply')).map(r => r.innerText.trim()),
        ens: Array.from(document.querySelectorAll('#result .reply .en')).map(r => r.innerText.trim()),
        inputs: { context: document.getElementById('context').value, intent: document.getElementById('intent').value },
        draftCount: txt('#draftCount')
      };
    });
  }
  async function waitResult(timeout = 100000) {
    await page.waitForFunction(() => {
      const st = document.getElementById('status').innerText.trim();
      return st === '完成' || (document.getElementById('errBox').innerText.trim().length > 0);
    }, null, { timeout }).catch(() => {});
    await sleep(300);
    return readState();
  }
  function replyOk(replies) { return replies.length === 3 && replies.every(r => /[A-Za-z]{4,}/.test(r)); }

  // ---------- 1. 新开 ----------
  await page.goto(URL, { waitUntil: 'domcontentloaded' });
  await page.waitForFunction(() => document.getElementById('modelSelect') && document.getElementById('modelSelect').options.length > 0, null, { timeout: 30000 }).catch(() => {});
  await sleep(1000);
  const models = await page.locator('#modelSelect option').count();
  check('1 新开页面模型列表加载', models > 0, 'models=' + models);
  const s0 = await readState();
  check('1 新开页面无报错', s0.err === '', s0.err.slice(0, 120));

  // ---------- 2. 只填意图（用户原句） ----------
  await page.fill('#context', '');
  await page.fill('#intent', 'should 我还要考试我好累');
  await page.tap('#goBtn');
  let s = await waitResult();
  await page.screenshot({ path: SHOTS + '/01_intent_only.png', fullPage: true });
  check('2 只填意图生成成功(3条)', replyOk(s.replies) && s.err === '', 'status=' + s.status + ' err=' + s.err.slice(0, 100));
  const subBlock2 = s.blocks.find(b => b.startsWith('对方潜台词')) || '';
  check('2 只填意图时没有把意图当对方潜台词', !/他说|对方(说|表示|想要|要)/.test(subBlock2) && !/考试/.test(subBlock2), subBlock2 || '(无潜台词块)');
  const en2 = s.ens.join(' || ');
  check('2 回复表达的是"我要考试我好累"', /exam|test/i.test(en2) && /tired|exhaust|wiped|dead|bushed|drained/i.test(en2), en2.replace(/\n/g, ' | ').slice(0, 260));
  check('2 英文回复纯英文/无"he said"', s.ens.length === 3 && s.ens.every(t => !/[\u4e00-\u9fff]/.test(t)) && !/he said/i.test(en2), en2.slice(0,120));

  // ---------- 3. 继续调整 ----------
  await page.fill('#refineInput', '再俏皮一点');
  await page.tap('#refineBtn');
  await page.waitForFunction(() => /改好了|失败/.test(document.getElementById('refineStatus').innerText) || document.getElementById('errBox').innerText.trim(), null, { timeout: 100000 }).catch(() => {});
  await sleep(300);
  s = await readState();
  await page.screenshot({ path: SHOTS + '/02_refined.png', fullPage: true });
  check('3 继续调整(再俏皮一点)成功', /改好了/.test(s.refineStatus) && replyOk(s.replies), 'refineStatus=' + s.refineStatus + ' err=' + s.err.slice(0, 80));

  // ---------- 4. 重新生成3条 ----------
  await page.tap('#regenBtn');
  await page.waitForFunction(() => /改好了|失败/.test(document.getElementById('refineStatus').innerText) || document.getElementById('errBox').innerText.trim(), null, { timeout: 100000 }).catch(() => {});
  await sleep(300);
  s = await readState();
  check('4 重新生成3条成功', /改好了/.test(s.refineStatus) && replyOk(s.replies), 'err=' + s.err.slice(0, 80));

  // ---------- 5. 有对方消息 + 意图 ----------
  await page.fill('#context', 'I feel so drained... got a quiz tomorrow morning');
  await page.fill('#intent', 'should 我还要考试我好累');
  await page.tap('#goBtn');
  s = await waitResult();
  await page.screenshot({ path: SHOTS + '/03_ctx_plus_intent.png', fullPage: true });
  check('5 对方消息+意图生成成功', replyOk(s.replies) && s.err === '', s.err.slice(0, 80));
  const subBlock5 = s.blocks.find(b => b.startsWith('对方潜台词')) || '';
  check('5 潜台词讲的是对方的话不是把意图当对方消息', subBlock5.length > 0 && !/他说他要考试|对方.*(还要|也要)考试|对方.*说.*考试/.test(subBlock5), subBlock5.slice(0, 120));
  const en5 = s.ens.join(' || ');
  check('5 回复仍表达用户自己的意图(考试+累)', /exam|quiz|test/i.test(en5) && /tired|exhaust|wiped|dead|drained|knackered/i.test(en5), en5.replace(/\n/g, ' | ').slice(0, 260));

  // ---------- 6. 新建对象 + 记忆 ----------
  await page.tap('.person-add');
  await sleep(500);
  const personOk = await page.evaluate(() => JSON.parse(localStorage.getItem('ct_people') || '[]').length === 1);
  check('6 新建对象并写入记忆(ct_people)', personOk);
  await page.fill('#intent', '我明天还有考试，今天先不聊了');
  await page.fill('#context', '');
  await page.tap('#goBtn');
  s = await waitResult();
  await page.screenshot({ path: SHOTS + '/04_with_person.png', fullPage: true });
  check('6 带记忆生成成功', replyOk(s.replies) && s.err === '', s.err.slice(0, 80));

  // ---------- 7. 收藏 + 草稿 + 开始下一句 ----------
  const favBtn = page.locator('#result .reply').first().locator('button', { hasText: '收藏' });
  await favBtn.click();
  await sleep(200);
  const favOk = await page.evaluate(() => { const ps = JSON.parse(localStorage.getItem('ct_people') || '[]'); return ps[0].favs && ps[0].favs.length === 1; });
  check('7 收藏第一轮回复写入对象收藏', favOk);
  const draftBtn = page.locator('#result .reply').nth(1).locator('button', { hasText: '草稿' });
  await draftBtn.click();
  await sleep(200);
  const d1 = await page.evaluate(() => JSON.parse(localStorage.getItem('ct_drafts') || '[]').length);
  check('7 ＋草稿写入草稿箱', d1 === 1, 'drafts=' + d1);
  await page.tap('#nextRoundBtn');
  await sleep(400);
  s = await readState();
  const d2 = await page.evaluate(() => JSON.parse(localStorage.getItem('ct_drafts') || '[]').length);
  check('7 开始下一句:清空输入+推荐回复自动入草稿箱', s.inputs.context === '' && s.inputs.intent === '' && d2 >= 2, 'drafts=' + d2 + ' draftCount=' + s.draftCount);

  // ---------- 8. 输入实时保存 + 刷新恢复 ----------
  await page.fill('#context', 'see you tmr');
  await page.fill('#intent', '好的明天见');
  await sleep(300);
  await page.reload({ waitUntil: 'commit', timeout: 60000 }).catch(()=>{});
  await page.waitForSelector('#context', { timeout: 30000 }).catch(()=>{});
  await sleep(3500);
  s = await readState();
  check('8 刷新后输入还在(ct_inputs 不丢)', s.inputs.context === 'see you tmr' && s.inputs.intent === '好的明天见', JSON.stringify(s.inputs));

  // ---------- 9. 设置抽屉:切 key 模式默认值 + 错 key 人话报错 + 保存 ----------
  await page.tap('#settingsBtn');
  await sleep(300);
  await page.tap('#segKey');
  await sleep(200);
  const defs = await page.evaluate(() => ({ base: document.getElementById('apiBase').value, model: document.getElementById('apiModel').value }));
  check('9 切"填自己的key"自动补默认地址/模型', defs.base === 'https://api.deepseek.com/v1' && defs.model === 'deepseek-chat', JSON.stringify(defs));
  await page.fill('#apiKey', 'sk-fake-key-e2e');
  await page.tap('#testKeyBtn');
  await page.waitForFunction(() => /✗|✓/.test(document.getElementById('keyStatus').innerText), null, { timeout: 20000 }).catch(() => {});
  const ks = await page.evaluate(() => document.getElementById('keyStatus').innerText);
  check('9 错 key 测试连接给出人话(401/无效)', /✗/.test(ks) && !/\{"error"/.test(ks), ks.slice(0, 120));
  await page.tap('#segKeyless');
  await sleep(200);
  await page.tap('#closeDrawer');
  await sleep(300);

  // ---------- 10. 错误分支:429 限流可见 ----------
  await page.route('**/.cloud/llm/chat/completions**', r => r.fulfill({ status: 429, contentType: 'application/json', body: JSON.stringify({ error: { message: 'rate limit exceeded' } }) }));
  await page.fill('#context', 'hello');
  await page.fill('#intent', '你好');
  await page.tap('#goBtn');
  await sleep(2500);
  s = await readState();
  const toastVis = await page.evaluate(() => { const t = document.getElementById('toast'); const r = t.getBoundingClientRect(); return { op: getComputedStyle(t).opacity, inv: r.top >= 0 && r.bottom <= innerHeight && r.width > 0, text: t.innerText }; });
  await page.screenshot({ path: SHOTS + '/05_rate_limit.png', fullPage: true });
  check('10 429 限流提示是人话且两处可见', /限流|频繁|免费额度|稍后再试/.test(s.err) && toastVis.op === '1' && toastVis.inv && s.inputs.intent === '你好', 'err=' + s.err.slice(0, 90) + ' toast=' + JSON.stringify(toastVis).slice(0, 120));

  check('无 JS 运行时错误', pageErrs.length === 0, pageErrs.join(' | ').slice(0, 200));

  fs.writeFileSync(SHOTS + '/report.json', JSON.stringify({ when: new Date().toISOString(), results, pageErrs }, null, 2));
  const pass = results.filter(x => x.startsWith('PASS')).length;
  console.log('\nSUMMARY ' + pass + '/' + results.length + ' PASS');
  await browser.close();
})().catch(e => { console.error('FATAL', e); process.exit(1); });
