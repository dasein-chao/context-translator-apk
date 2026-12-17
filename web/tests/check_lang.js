const { chromium } = require('playwright');
(async()=>{
  const b=await chromium.launch({headless:true,executablePath:'C:/Program Files/Google/Chrome/Application/chrome.exe'});
  const ctx=await b.newContext({viewport:{width:390,height:844},isMobile:true,hasTouch:true});
  const p=await ctx.newPage();
  await p.route('**/.cloud/database/**', r=>r.fulfill({status:200,contentType:'application/json',body:'[]'}));
  for (const url of ['http://127.0.0.1:8123/index.html?sharecode=CNR3EMSLA3','http://127.0.0.1:8123/guide.html']) {
    await p.goto(url,{waitUntil:'domcontentloaded'});
    await p.waitForTimeout(1500);
    const lines=await p.evaluate(()=>document.body.innerText.split('\n').map(s=>s.trim()).filter(Boolean));
    const eng=lines.filter(l=>/[A-Za-z]{3,}\s+[A-Za-z]{2,}/.test(l) && !/[\u4e00-\u9fff]/.test(l));
    console.log(url.split('/').pop(), 'english lines:', eng.length, JSON.stringify(eng.slice(0,10)));
  }
  await b.close();
})();
