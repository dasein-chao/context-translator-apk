// 给教程页截真实界面图（本地 8123 + 桩云 SDK，不碰真实云端数据）
const { chromium } = require('playwright');
const fs = require('fs');
const PAGE_URL = 'http://127.0.0.1:8123/index.html';
const OUT = 'C:/Users/lenovo/WorkBuddy/2026-12-15-18-53-31/context-translator/guide';

const GOOD = JSON.stringify({
  subtext: '嘴上说你去学习，其实有点舍不得',
  relation_read: '暧昧拉扯期，语气轻松带一点撒娇',
  replies: [
    { style: '俏皮', recommended: true, en: "Don't miss me too much while you're at it 😉", zh: '别太想我哦', tip: "不说 don't think about me" },
    { style: '温柔', recommended: false, en: "I'll behave, promise. Go study!", zh: '我会乖乖的，去学习吧', tip: '' },
    { style: '简短', recommended: false, en: 'Excuses, excuses 😏', zh: '借口真多', tip: '口语重复表调侃' }
  ]
});

const STUB = `
window.WorkBuddyCloud = { createWorkBuddyCloud: function(cfg){
  return {
    llm: {
      models: { list: async function(){ return [{id:'deepseek-v4-pro', name:'DeepSeek V4 Pro', disabled:false}]; } },
      chat: { completions: { create: async function*(){ yield { choices: [{ delta: { content: ${JSON.stringify(GOOD)} } }] }; } } }
    },
    database: { from: function(){ return {
      select: function(){ return { eq: function(){ return Promise.resolve({ data: [], error: null }); } }; },
      upsert: function(row){ return Promise.resolve({ data: [row], error: null }); }
    }; } }
  };
} };
`;

(async () => {
  fs.mkdirSync(OUT, { recursive: true });
  const browser = await chromium.launch({ headless: true, executablePath: 'C:/Program Files/Google/Chrome/Application/chrome.exe' });
  const ctx = await browser.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true, deviceScaleFactor: 2 });
  const page = await ctx.newPage();
  await page.route('**/index.global.js', r => r.fulfill({ status: 200, contentType: 'application/javascript', body: STUB }));
  const errs = [];
  page.on('pageerror', e => errs.push(e.message));

  await page.goto(PAGE_URL, { waitUntil: 'domcontentloaded' });
  await page.waitForTimeout(1500);
  await page.screenshot({ path: OUT + '/01_home.png' });

  // 填语境 → 生成 → 截结果
  await page.fill('#context', "You're just making excuses e hahahah alright, go study over there, didi");
  await page.fill('#intent', '不要太想我');
  await page.tap('#goBtn');
  await page.waitForFunction(() => document.querySelectorAll('#result .reply').length >= 3, null, { timeout: 15000 }).catch(() => {});
  await page.waitForTimeout(400);
  await page.screenshot({ path: OUT + '/02_result.png', fullPage: true });

  // 设置抽屉：顶部（免密钥 / 自己 key）
  await page.tap('#settingsBtn');
  await page.waitForTimeout(400);
  await page.screenshot({ path: OUT + '/03_settings_top.png' });
  // 抽屉滚到底（GitHub 私有仓备份区）
  await page.evaluate(() => { const d = document.getElementById('drawer'); d.scrollTop = d.scrollHeight; });
  await page.waitForTimeout(300);
  await page.screenshot({ path: OUT + '/04_settings_backup.png' });

  console.log('shots done, pageerrors=' + errs.length, errs.join(' | '));
  await browser.close();
})();
