const { chromium } = require('playwright');
(async () => {
  const b = await chromium.launch({ headless: true, executablePath: 'C:/Program Files/Google/Chrome/Application/chrome.exe' });
  const ctx = await b.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true });
  const p = await ctx.newPage();
  await p.route('**/.cloud/database/**', r => r.fulfill({ status: 200, contentType: 'application/json', body: '[]' }));
  await p.goto('http://127.0.0.1:8123/index.html?sharecode=CNR3EMSLA3', { waitUntil: 'domcontentloaded' });
  await p.waitForFunction(() => document.getElementById('modelSelect') && document.getElementById('modelSelect').options.length > 0, null, { timeout: 30000 }).catch(()=>{});
  await p.waitForTimeout(800);
  const out = {};
  // case 1: 有对方消息
  await p.fill('#context', "Yesss I'm so exhausted. Tomorrow I have french and English exams");
  await p.fill('#intent', '不打扰你复习了，加油');
  await p.tap('#goBtn');
  await p.waitForFunction(() => document.getElementById('status').innerText.trim() === '完成' || document.getElementById('errBox').innerText.trim(), null, { timeout: 100000 }).catch(()=>{});
  await p.waitForTimeout(400);
  out.case1 = await p.evaluate(() => ({
    err: document.getElementById('errBox').innerText.trim(),
    titles: Array.from(document.querySelectorAll('#result .block-t')).map(x => x.innerText.trim()),
    translation: (document.querySelector('#result .translation') || {}).innerText || '',
    glossCount: document.querySelectorAll('#result .gloss').length,
    glossSample: Array.from(document.querySelectorAll('#result .gloss')).slice(0,2).map(x => x.innerText.trim()),
    replyCount: document.querySelectorAll('#result .reply').length
  }));
  await p.screenshot({ path: 'e2e/10_translate_breakdown.png', fullPage: true });
  // case 2: 只填意图
  await p.fill('#context', '');
  await p.fill('#intent', 'should 我还要考试我好累');
  await p.tap('#goBtn');
  await p.waitForFunction(() => document.getElementById('status').innerText.trim() === '完成' || document.getElementById('errBox').innerText.trim(), null, { timeout: 100000 }).catch(()=>{});
  await p.waitForTimeout(400);
  out.case2 = await p.evaluate(() => ({
    err: document.getElementById('errBox').innerText.trim(),
    titles: Array.from(document.querySelectorAll('#result .block-t')).map(x => x.innerText.trim()),
    translation: (document.querySelector('#result .translation') || {}).innerText || '',
    glossCount: document.querySelectorAll('#result .gloss').length,
    replyCount: document.querySelectorAll('#result .reply').length,
    ens: Array.from(document.querySelectorAll('#result .reply .en')).map(x => x.innerText.trim())
  }));
  console.log(JSON.stringify(out, null, 1));
  await b.close();
})().catch(e => { console.error('FATAL', e); process.exit(1); });
