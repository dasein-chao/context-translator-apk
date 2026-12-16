// 把云端备份表 ct_backup 的最新快照镜像进私有 GitHub 仓库 context-translator-data
// 用法: node backup_to_github.js   （需要在装有本机 SSH key 的环境跑）
// 流程: 读云端 -> 和仓库里的 latest.json 比对 -> 有变化就写 snapshots/<时间>.json + latest.json -> commit -> push
const fs = require('fs');
const path = require('path');
const { execFileSync } = require('child_process');

const HERE = __dirname;
const REPO = path.resolve(HERE, '..', 'context-translator-data');
const html = fs.readFileSync(path.join(HERE, 'index.html'), 'utf8');
const EP = (html.match(/endpoint:\s*'([^']+)'/) || [])[1];
const PK = (html.match(/publishableKey:\s*'([^']+)'/) || [])[1];
if (!EP || !PK) { console.error('读不到 endpoint / publishableKey'); process.exit(1); }

function git(args) {
  return execFileSync('git', args, {
    cwd: REPO,
    env: Object.assign({}, process.env, {
      GIT_SSH_COMMAND: 'ssh -i "' + require('path').join(require('os').homedir(), '.ssh', 'id_ed25519').replace(/\\/g, '/') + '" -o StrictHostKeyChecking=accept-new -o BatchMode=yes'
    }),
    encoding: 'utf8'
  });
}
function stamp(ts) {
  const d = new Date(ts);
  const p = n => ('0' + n).slice(-2);
  return d.getFullYear() + '-' + p(d.getMonth() + 1) + '-' + p(d.getDate()) + '_' + p(d.getHours()) + p(d.getMinutes()) + p(d.getSeconds());
}

(async () => {
  const r = await fetch(EP + '/.cloud/database/rest/ct_backup?select=slot,rev,updated_at,data', {
    headers: { 'x-wb-webapp-access-key': PK, Origin: EP }
  });
  if (!r.ok) { console.error('读云端失败 HTTP ' + r.status); process.exit(2); }
  const rows = await r.json();
  const row = Array.isArray(rows) ? rows[0] : null;
  if (!row || !row.data) { console.log('云端暂时没有快照，跳过（页面打开并产生数据后会自动出现）'); process.exit(0); }

  const latestPath = path.join(REPO, 'latest.json');
  const data = row.data;
  if (fs.existsSync(latestPath)) {
    try {
      const prev = JSON.parse(fs.readFileSync(latestPath, 'utf8'));
      if (prev && prev.data && JSON.stringify(prev.data) === JSON.stringify(data)) {
        console.log('云端内容与仓库 latest.json 一致，无变化，不提交');
        process.exit(0);
      }
    } catch (e) {}
  }

  fs.mkdirSync(path.join(REPO, 'snapshots'), { recursive: true });
  const payload = JSON.stringify({ savedAt: data.savedAt || row.rev, updatedAt: row.updated_at, data: data }, null, 2);
  const name = 'snapshots/' + stamp(data.savedAt || Date.now()) + '.json';
  fs.writeFileSync(path.join(REPO, name), payload);
  fs.writeFileSync(latestPath, payload);

  git(['add', '-A']);
  git(['-c', 'user.name=dasein-chao', '-c', 'user.email=dasein-chao@users.noreply.github.com',
       'commit', '-q', '-m', 'backup ' + new Date(data.savedAt || Date.now()).toISOString()]);
  git(['push', '-q', 'origin', 'HEAD:main']);
  console.log('已镜像到私有仓库: ' + name);
})().catch(e => { console.error('备份失败: ' + (e && e.message || e)); process.exit(3); });
