const { chromium } = require('playwright');
const URL = 'http://127.0.0.1:8123/index.html';
const SHOTS = 'C:/Users/lenovo/WorkBuddy/2026-12-15-18-53-31/context-translator/sim';
const fs = require('fs');
const results = [];
function check(name, pass, detail) { results.push((pass ? 'PASS ' : 'FAIL ') + name + (detail ? ' :: ' + detail : '')); }

const GOOD = JSON.stringify({
  replies: [
    { style: '俏皮', recommended: true, en: "Don't miss me too much while you're at it 😉", zh: '别太想我哦', tip: '不说 don\'t think about me' },
    { style: '温柔', recommended: false, en: "I'll behave, promise. Go study!", zh: '我会乖乖的，去学习吧', tip: '' },
    { style: '简短', recommended: false, en: 'Excuses, excuses 😏', zh: '借口真多', tip: '口语重复表调侃' }
  ]
});

(async () => {
  if (!fs.existsSync(SHOTS)) fs.mkdirSync(SHOTS);
  const browser = await chromium.launch({ headless: true, executablePath: 'C:/Program Files/Google/Chrome/Application/chrome.exe' });
  const ctx = await browser.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true });
  const page = await ctx.newPage();
  const errs = [];
  page.on('pageerror', e => errs.push('[pageerror] ' + e.message));
  page.on('console', m => { if (m.type() === 'error') errs.push('[console.error] ' + m.text().slice(0, 160)); });

  // ---------- 1. fresh open ----------
  await page.goto(URL, { waitUntil: 'domcontentloaded' });
  await page.waitForTimeout(1800);
  check('首次打开无红色报错', await page.evaluate(() => document.getElementById('errBox').innerText.trim() === ''), await page.evaluate(() => document.getElementById('errBox').innerText.trim().slice(0, 80)));
  check('草稿箱空态隐藏两个大按钮', await page.evaluate(() => {
    const a = document.getElementById('draftCopyAll'), b = document.getElementById('draftClear');
    return getComputedStyle(a).display === 'none' && getComputedStyle(b).display === 'none';
  }));

  // ---------- 2. key mode defaults ----------
  await page.tap('#settingsBtn');
  await page.waitForTimeout(300);
  await page.tap('#segKey');
  await page.waitForTimeout(200);
  const defaults = await page.evaluate(() => ({ base: document.getElementById('apiBase').value, model: document.getElementById('apiModel').value }));
  check('切到填自己的key自动补默认地址/模型', defaults.base === 'https://api.deepseek.com/v1' && defaults.model === 'deepseek-chat', JSON.stringify(defaults));
  await page.screenshot({ path: SHOTS + '/10_key_mode_defaults.png' });

  // ---------- 3. test with fake key (real network to deepseek => 401) ----------
  await page.fill('#apiKey', 'sk-fake-key-for-test');
  await page.tap('#testKeyBtn');
  await page.waitForFunction(() => /✗|✓/.test(document.getElementById('keyStatus').textContent), null, { timeout: 15000 }).catch(() => {});
  let ks = await page.evaluate(() => document.getElementById('keyStatus').innerText);
  check('填错key点测试给出明确401提示', /✗/.test(ks) && /401/.test(ks) && !/\{"/.test(ks), ks.slice(0, 100));
  await page.screenshot({ path: SHOTS + '/11_key_bad.png' });

  // ---------- 4. test with unreachable host ----------
  await page.fill('#apiBase', 'https://no-such-host-xyz.invalid/v1');
  await page.tap('#testKeyBtn');
  await page.waitForFunction(() => /✗/.test(document.getElementById('keyStatus').textContent), null, { timeout: 20000 }).catch(() => {});
  ks = await page.evaluate(() => document.getElementById('keyStatus').innerText);
  check('地址连不上给出人话提示', /✗/.test(ks) && /连不上|超时/.test(ks), ks.slice(0, 100));

  // ---------- 5. close drawer without blurring again; settings persisted & oninput saved ----------
  await page.fill('#apiBase', 'https://api.deepseek.com/v1');
  await page.fill('#apiKey', 'sk-mock-123456');
  await page.fill('#apiModel', 'deepseek-chat');
  // don't click test; just close drawer with the X
  await page.tap('#closeDrawer');
  await page.waitForTimeout(200);
  const saved = await page.evaluate(() => JSON.parse(localStorage.getItem('ct_settings') || '{}'));
  check('关抽屉后key三项已保存(边输边存)', saved.apiKey === 'sk-mock-123456' && saved.mode === 'key' && saved.apiModel === 'deepseek-chat', JSON.stringify(saved).replace(/sk-mock-\d+/, 'sk-mock-***'));

  // ---------- 6. mock chat completions -> success flow ----------
  let chatHits = 0;
  await page.route('**/chat/completions', async route => {
    chatHits++;
    await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ choices: [{ message: { content: GOOD } }] }) });
  });
  await page.fill('#context', "You're just making excuses e hahahah alright, go study over there, didi");
  await page.fill('#intent', '不要太想我');
  await page.tap('#goBtn');
  await page.waitForFunction(() => /完成|失败|异常/.test(document.getElementById('status').textContent) || document.querySelectorAll('.reply').length > 0, null, { timeout: 10000 }).catch(() => {});
  await page.waitForTimeout(400);
  const after = await page.evaluate(() => ({
    status: document.getElementById('status').innerText,
    replies: document.querySelectorAll('.reply').length,
    err: document.getElementById('errBox').innerText.trim(),
    refineShown: getComputedStyle(document.getElementById('refineCard')).display !== 'none'
  }));
  check('自己的key生成成功并显示3条', after.replies === 3 && /完成 · 用的是你填的 Key/.test(after.status) && after.err === '', JSON.stringify(after));
  check('生成后出现继续调整区', after.refineShown);
  await page.screenshot({ path: SHOTS + '/12_key_success.png', fullPage: true });

  // ---------- 7. mock API error -> readable + visible toast ----------
  await page.unroute('**/chat/completions');
  await page.route('**/chat/completions', async route => {
    await route.fulfill({ status: 402, contentType: 'application/json', body: JSON.stringify({ error: { message: 'Insufficient Balance', type: 'unknown_error' } }) });
  });
  await page.tap('#goBtn');
  await page.waitForTimeout(1200);
  const errState = await page.evaluate(() => {
    const t = document.getElementById('toast');
    const r = t.getBoundingClientRect();
    const cs = getComputedStyle(t);
    return {
      err: document.getElementById('errBox').innerText.trim(),
      toast: t.innerText, toastOpacity: cs.opacity,
      inViewport: r.top >= 0 && r.bottom <= innerHeight && r.width > 0,
      scrollY: window.scrollY
    };
  });
  check('API报错翻成人话(不甩JSON)', /余额不足/.test(errState.err) && !/\{"error"/.test(errState.err), errState.err.slice(0, 100));
  check('报错时屏幕底部有浮条提示(不在顶部也能看到)', errState.toastOpacity === '1' && errState.inViewport && /余额不足/.test(errState.toast), JSON.stringify({ o: errState.toastOpacity, v: errState.inViewport, t: errState.toast.slice(0, 40) }));
  await page.screenshot({ path: SHOTS + '/13_key_error_toast.png' });

  // ---------- 8. reload persists ----------
  await page.unroute('**/chat/completions');
  await page.reload({ waitUntil: 'domcontentloaded' });
  await page.waitForTimeout(1500);
  await page.tap('#settingsBtn');
  await page.waitForTimeout(300);
  const persist = await page.evaluate(() => ({
    base: document.getElementById('apiBase').value,
    key: document.getElementById('apiKey').value,
    model: document.getElementById('apiModel').value,
    keyInfoShown: getComputedStyle(document.getElementById('keyInfo')).display !== 'none'
  }));
  check('刷新后key模式与三项都还在', persist.base === 'https://api.deepseek.com/v1' && persist.key === 'sk-mock-123456' && persist.model === 'deepseek-chat' && persist.keyInfoShown, JSON.stringify(persist).replace(/sk-mock-\d+/, '***'));
  await page.screenshot({ path: SHOTS + '/14_after_reload.png' });

  console.log(results.join('\n'));
  console.log('--- page errors ---\n' + (errs.join('\n') || '(none)'));
  await browser.close();
})();
