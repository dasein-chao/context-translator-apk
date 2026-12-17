const { chromium } = require('playwright');
const ok = (n,p,d)=>console.log((p?'PASS ':'FAIL ')+n+(d?' :: '+d:''));
(async()=>{
  const b=await chromium.launch({headless:true,executablePath:'C:/Program Files/Google/Chrome/Application/chrome.exe'});
  const ctx=await b.newContext({viewport:{width:390,height:844},isMobile:true,hasTouch:true});
  const p=await ctx.newPage();
  await p.route('**/.cloud/database/**', r=>r.fulfill({status:200,contentType:'application/json',body:'[]'}));
  let answers=['测试对象A','一起吃鸡的语伴']; let idx=0;
  p.on('dialog', async d=>{ if(d.type()==='confirm'){ await d.accept(); } else { await d.accept(answers[idx++]||''); } });
  await p.goto('http://127.0.0.1:8123/index.html?sharecode=CNR3EMSLA3',{waitUntil:'domcontentloaded'});
  await p.waitForFunction(()=>document.getElementById('personBar'),null,{timeout:15000});
  await p.waitForTimeout(500);
  // 新建对象
  await p.locator('.person-add').click();
  await p.waitForTimeout(300);
  let st=await p.evaluate(()=>({people:JSON.parse(localStorage.getItem('ct_people')||'[]'),cur:JSON.parse(localStorage.getItem('ct_current')||'""')}));
  ok('新建对象写入 ct_people 并设为当前', st.people.length===1 && st.people[0].name==='测试对象A' && st.cur==='测试对象A', JSON.stringify(st).slice(0,140));
  // 编辑资料保存
  const panel=p.locator('.edit-panel');
  await p.evaluate(()=>{const e=[...document.querySelectorAll('.draft-toggle')].find(x=>x.textContent.includes('编辑资料')); if(e) e.click();});
  const tas=panel.locator('textarea');
  await tas.nth(0).fill('Ate');
  await tas.nth(1).fill('改了背景');
  await p.evaluate(()=>{const e=[...document.querySelectorAll('.edit-panel .save-btn')].find(x=>x.textContent.trim()==='保存'); if(e) e.click();});
  await p.waitForTimeout(200);
  st=await p.evaluate(()=>JSON.parse(localStorage.getItem('ct_people')||'[]')[0]);
  ok('编辑资料保存(称呼+背景)', st.address==='Ate' && st.notes==='改了背景', JSON.stringify(st).slice(0,140));
  // 删除对象
  await p.evaluate(()=>{const e=[...document.querySelectorAll('.draft-toggle')].find(x=>x.textContent.includes('编辑资料')); if(e) e.click();});
  await p.evaluate(()=>{const e=[...document.querySelectorAll('.edit-panel .save-btn')].find(x=>x.textContent.includes('删除这个对象')); if(e) e.click();});
  await p.waitForTimeout(300);
  st=await p.evaluate(()=>({people:JSON.parse(localStorage.getItem('ct_people')||'[]'),cur:JSON.parse(localStorage.getItem('ct_current')||'""')}));
  ok('删除对象后列表和当前对象清空', st.people.length===0 && st.cur==='', JSON.stringify(st));
  await b.close();
})().catch(e=>{console.error('FATAL',e);process.exit(1);});
