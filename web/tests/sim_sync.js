// 云备份（ct_backup）端到端模拟：用桩替换云 SDK，验证"自动存云端 / 换设备自动恢复 / 失败重试 / 合并"
const { chromium } = require('playwright');
const URL = 'http://127.0.0.1:8123/index.html';
const SHOTS = 'C:/Users/lenovo/WorkBuddy/2026-12-15-18-53-31/context-translator/sim';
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
            return Promise.resolve({ data: row ? [{data: row}] : [], error: null });
          } };
        },
        upsert: function(row, opt){
          window.__pushed = window.__pushed || [];
          window.__pushed.push(JSON.parse(JSON.stringify(row)));
          if (window.__failPush) return Promise.resolve({ error: { message: 'mock push failed' } });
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

  async function newPage(init) {
    const ctx = await browser.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true });
    if (init) await ctx.addInitScript(init);
    const page = await ctx.newPage();
    await page.route('**/index.global.js', r => r.fulfill({ status: 200, contentType: 'application/javascript', body: STUB }));
    const errs = [];
    page.on('pageerror', e => errs.push('[pageerror] ' + e.message));
    page.on('console', m => { if (m.type() === 'error') errs.push('[console.error] ' + m.text().slice(0, 140)); });
    return { ctx, page, errs };
  }
  const tagOf = p => p.evaluate(() => ({ t: document.getElementById('syncTag').textContent, cls: document.getElementById('syncTag').className }));
  const pushedOf = p => p.evaluate(() => window.__pushed || []);

  // ---------- A. 全新设备 + 云端为空：输入 → 自动推送 ----------
  {
    const { ctx, page, errs } = await newPage(null);
    await page.goto(URL, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(1200);
    let tag = await tagOf(page);
    check('A1 云端为空时状态就绪、不瞎推', /就绪/.test(tag.t) && (await pushedOf(page)).length === 0, JSON.stringify(tag));

    await page.fill('#context', 'You are just making excuses haha');
    await page.fill('#intent', '别太想我');
    await page.waitForTimeout(2200);
    const pushed = await pushedOf(page);
    tag = await tagOf(page);
    const last = pushed[pushed.length - 1];
    check('A2 输入后自动存云端(slot=default)', pushed.length >= 1 && last.slot === 'default' && last.data.inputs.context === 'You are just making excuses haha' && last.data.inputs.intent === '别太想我', 'pushes=' + pushed.length);
    check('A3 保存成功状态文字可见', /已存云端/.test(tag.t) && /ok/.test(tag.cls), tag.t);
    check('A4 无页面报错', errs.length === 0, errs.join(' | '));
    await page.screenshot({ path: SHOTS + '/20_sync_saved.png' });
    await ctx.close();
  }

  // ---------- B. 换设备（新浏览器无本地数据）→ 打开自动恢复 ----------
  {
    const remote = {
      v: 1, savedAt: Date.now() - 60000,
      people: [{ name: 'Ate', address: 'didi', notes: '互称姐弟', history: [{ them: 'hi', mine: 'hello' }], favs: ['Good job'] }],
      current: 'Ate',
      corpus: [{ expr: 'hit it off', meaning: '一见如故', usage: '自定义' }],
      drafts: [{ en: 'I will behave', zh: '我会乖乖的', ts: Date.now() - 5000 }],
      inputs: { context: 'she said: go study', intent: '催我学习' },
      settings: { mode: 'keyless', apiBase: '', apiModel: '', model: 'deepseek-v4-pro' }
    };
    const { ctx, page, errs } = await newPage('window.__mockRow = ' + JSON.stringify(remote) + ';');
    await page.goto(URL, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(1500);
    const st = await page.evaluate(() => ({
      ctx: document.getElementById('context').value,
      intent: document.getElementById('intent').value,
      chips: Array.from(document.querySelectorAll('#personBar .chip')).map(x => x.textContent),
      draftCount: document.getElementById('draftCount').textContent,
      memStat: document.getElementById('memStat').textContent,
      draftRows: document.querySelectorAll('#draftList .fav-item').length
    }));
    const tagB = await tagOf(page);
    check('B1 新设备打开：输入框内容从云端恢复', st.ctx === 'she said: go study' && st.intent === '催我学习', JSON.stringify({ c: st.ctx, i: st.intent }));
    check('B2 对象/草稿/统计从云端恢复', st.chips.indexOf('Ate') >= 0 && st.draftRows === 1 && /2 轮对话|1 轮对话/.test(st.memStat), JSON.stringify(st));
    check('B3 状态显示已从云端恢复', /已从云端恢复/.test(tagB.t) && /ok/.test(tagB.cls), tagB.t);
    check('B4 恢复后不重复推送', (await pushedOf(page)).length === 0);
    check('B5 无页面报错', errs.length === 0, errs.join(' | '));
    await page.screenshot({ path: SHOTS + '/21_sync_restored.png' });
    await ctx.close();
  }

  // ---------- C. 本机有旧数据（从未上过云） + 云端也有 → 合并，不覆盖 ----------
  {
    const remote = {
      v: 1, savedAt: Date.now() - 60000,
      people: [{ name: 'Ate', address: '', notes: '云端里的背景', history: [], favs: [] }],
      current: 'Ate', corpus: [], drafts: [], inputs: {}, settings: { mode: 'keyless' }
    };
    // 本机旧数据：ct_people 有"小明"，没有 ct_saved_at
    const init = `
      window.__mockRow = ${JSON.stringify(remote)};
      localStorage.setItem('ct_people', JSON.stringify([{name:'小明',address:'',notes:'本机旧数据',history:[],favs:[]}]));
      localStorage.setItem('ct_current', JSON.stringify('小明'));
    `;
    const { ctx, page, errs } = await newPage(init);
    await page.goto(URL, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(2400);
    const pushed = await pushedOf(page);
    const last = pushed[pushed.length - 1];
    const chips = await page.evaluate(() => Array.from(document.querySelectorAll('#personBar .chip')).map(x => x.textContent));
    check('C1 合并后两个对象都在(云端Ate + 本机小明)', chips.indexOf('Ate') >= 0 && chips.indexOf('小明') >= 0, JSON.stringify(chips));
    check('C2 合并结果已推回云端', last && last.data.people.length === 2, last ? ('people=' + last.data.people.length) : 'no push');
    check('C3 当前对象仍是本机选的', last && last.data.current === '小明', last ? last.data.current : '');
    check('C4 无页面报错', errs.length === 0, errs.join(' | '));
    await ctx.close();
  }

  // ---------- D. 本机更新（比云端新）→ 以本机为准上传 ----------
  {
    const remote = { v: 1, savedAt: Date.now() - 99999, people: [], current: '', corpus: [], drafts: [], inputs: { context: '旧内容' }, settings: {} };
    const init = `
      window.__mockRow = ${JSON.stringify(remote)};
      localStorage.setItem('ct_saved_at', String(Date.now()));
      localStorage.setItem('ct_inputs', JSON.stringify({intent:'新意图'}));
    `;
    const { ctx, page, errs } = await newPage(init);
    await page.goto(URL, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(2200);
    const pushed = await pushedOf(page);
    const last = pushed[pushed.length - 1];
    check('D1 本机更新时上传本机内容(不拿旧云端覆盖本机)', last && last.data.inputs.intent === '新意图' && await page.inputValue('#intent') === '新意图', last ? JSON.stringify(last.data.inputs) : 'no push');
    check('D2 无页面报错', errs.length === 0, errs.join(' | '));
    await ctx.close();
  }

  // ---------- E. 推送失败 → 明确提示可重试 → 点一下重试成功 ----------
  {
    const init = `window.__failPush = true;`;
    const { ctx, page, errs } = await newPage(init);
    await page.goto(URL, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(1000);
    await page.fill('#context', 'hello test');
    await page.waitForTimeout(2400);
    let tag = await tagOf(page);
    check('E1 推送失败时显示失败并可重试', /失败/.test(tag.t) && /bad/.test(tag.cls), tag.t);
    await page.evaluate(() => { window.__failPush = false; });
    await page.tap('#syncTag');
    await page.waitForTimeout(900);
    tag = await tagOf(page);
    check('E2 点状态标签重试成功', /已存云端/.test(tag.t) && /ok/.test(tag.cls), tag.t);
    check('E3 无页面报错', errs.length === 0, errs.join(' | '));
    await ctx.close();
  }

  // ---------- F. 云端更新 + 本机有没推上去的改动 → 合并（不拿云端覆盖本机，也不丢云端） ----------
  {
    const now = Date.now();
    const remote = {
      v: 1, savedAt: now - 1000,
      people: [{ name: 'Ate', address: '', notes: '云端背景', history: [{ them: 'a', mine: 'b', ts: 1 }], favs: ['f1'] }],
      current: 'Ate', corpus: [], drafts: [], inputs: {}, settings: { mode: 'keyless' }
    };
    const init = `
      window.__mockRow = ${JSON.stringify(remote)};
      localStorage.setItem('ct_pushed_at', '${now - 5000}');
      localStorage.setItem('ct_saved_at', '${now - 2000}');
      localStorage.setItem('ct_people', JSON.stringify([
        {name:'Ate', address:'', notes:'本机背景', history:[{them:'c',mine:'d',ts:2}], favs:['f2']},
        {name:'小明', address:'', notes:'只在本机', history:[], favs:[]}
      ]));
      localStorage.setItem('ct_current', JSON.stringify('Ate'));
    `;
    const { ctx, page, errs } = await newPage(init);
    await page.goto(URL, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(2600);
    const pushed = await pushedOf(page);
    const last = pushed[pushed.length - 1];
    const chips = await page.evaluate(() => Array.from(document.querySelectorAll('#personBar .chip')).map(x => x.textContent));
    const ate = last ? last.data.people.find(p => p.name === 'Ate') : null;
    check('F1 合并后对象都在(本机小明+云端Ate)', chips.indexOf('Ate') >= 0 && chips.indexOf('小明') >= 0, JSON.stringify(chips));
    check('F2 同名对象历史/收藏取并集不丢', !!ate && ate.history.length === 2 && ate.favs.length === 2, ate ? JSON.stringify(ate) : 'no push');
    check('F3 合并结果已推回云端', !!last && last.data.people.length === 2, last ? 'people=' + last.data.people.length : 'no push');
    check('F4 无页面报错', errs.length === 0, errs.join(' | '));
    await ctx.close();
  }

  console.log(results.join('\n'));
  console.log('SUMMARY: ' + results.filter(r => r.startsWith('PASS')).length + '/' + results.length + ' PASS');
  await browser.close();
})();
