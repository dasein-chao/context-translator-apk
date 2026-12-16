// 两台设备同一小时内各改云端：写入前必须先合并，不能后写覆盖先写（1 小时镜像窗口内不丢数据）
const { chromium } = require('playwright');
const PAGE_URL = 'http://127.0.0.1:8123/index.html';
const results = [];
function check(name, pass, detail) { results.push((pass ? 'PASS ' : 'FAIL ') + name + (detail ? ' :: ' + detail : '')); }

const STUB = `
window.WorkBuddyCloud = { createWorkBuddyCloud: function(cfg){
  return {
    llm: { models: { list: async function(){ return [{id:'deepseek-v4-pro', name:'DeepSeek V4 Pro', disabled:false}]; } } },
    database: { from: function(t){
      return {
        select: function(){
          return { eq: function(){
            var row = window.__mockRow ? JSON.parse(JSON.stringify(window.__mockRow)) : null;
            window.__selects = (window.__selects||0) + 1;
            return Promise.resolve({ data: row ? [{data: row}] : [], error: null });
          } };
        },
        upsert: function(row, opt){
          window.__pushed = window.__pushed || [];
          window.__pushed.push(JSON.parse(JSON.stringify(row)));
          window.__mockRow = JSON.parse(JSON.stringify(row.data));
          return Promise.resolve({ data: [row], error: null });
        }
      };
    } }
  };
} };
`;

(async () => {
  const browser = await chromium.launch({ headless: true, executablePath: 'C:/Program Files/Google/Chrome/Application/chrome.exe' });
  const ctx = await browser.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true });
  const page = await ctx.newPage();
  await page.route('**/index.global.js', r => r.fulfill({ status: 200, contentType: 'application/javascript', body: STUB }));
  const errs = [];
  page.on('pageerror', e => errs.push('[pageerror] ' + e.message));
  await page.goto(PAGE_URL, { waitUntil: 'domcontentloaded' });
  await page.waitForTimeout(1000);

  // 设备 A：先写下自己的输入（作为初始云端数据）
  await page.fill('#context', 'A 设备写的语境');
  await page.waitForTimeout(2200);

  // 模拟设备 B 在这期间往同一把 slot 写了新数据（新对象 Ate + 草稿 + 新输入）
  await page.evaluate(() => {
    window.__mockRow = {
      v: 1, savedAt: Date.now(),
      people: [{ name: 'Ate', address: 'didi', notes: 'B 设备加的', history: [{ them: 'hi', mine: 'hello', ts: 1 }], favs: ['Good job'] }],
      current: 'Ate',
      corpus: [{ expr: 'hit it off', meaning: '一见如故', usage: 'B' }],
      drafts: [{ en: 'B draft', zh: 'B 草稿', ts: Date.now() }],
      inputs: { context: 'B 的语境', intent: 'B 的意图' },
      settings: { mode: 'keyless', apiBase: '', apiModel: '', model: 'deepseek-v4-pro' }
    };
    window.__pushed = [];
  });

  // 设备 A 继续写 → 触发 push，应读到 B 的数据、合并后再写
  await page.fill('#intent', 'A 后写的新意图');
  await page.waitForTimeout(2300);
  const out = await page.evaluate(() => ({
    row: window.__mockRow,
    pushed: window.__pushed || [],
    inputVal: document.getElementById('intent').value,
    syncTag: document.getElementById('syncTag').textContent
  }));

  const names = (out.row.people || []).map(p => p.name);
  check('G1 后写不覆盖：B 的对象 Ate 还在', names.indexOf('Ate') >= 0, JSON.stringify(names));
  check('G2 A 的输入也在(没有被 B 的 inputs 盖掉)', out.row.inputs && out.row.inputs.intent === 'A 后写的新意图', JSON.stringify(out.row.inputs));
  check('G3 B 的草稿/语料都保留', (out.row.drafts || []).some(d => d.en === 'B draft') && (out.row.corpus || []).some(c => c.expr === 'hit it off'), JSON.stringify({ d: out.row.drafts, c: out.row.corpus }));
  check('G4 写入前确实先读了云端', await page.evaluate(() => (window.__selects || 0) >= 2), 'selects=' + await page.evaluate(() => window.__selects || 0));
  check('G5 推完界面输入没被清空', out.inputVal === 'A 后写的新意图', out.inputVal);
  check('G6 同步状态显示成功', /已存云端/.test(out.syncTag), out.syncTag);
  check('G7 无页面报错', errs.length === 0, errs.join(' | '));

  console.log(results.join('\n'));
  console.log('SUMMARY: ' + results.filter(r => r.startsWith('PASS')).length + '/' + results.length + ' PASS');
  await browser.close();
})();
