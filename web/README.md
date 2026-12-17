# 看哪翻哪 · 网页版

手机浏览器打开就能用的地道聊天回复助手：粘对方消息 + 用中文写想表达的意思 → 出 3 条不同分寸的英文回复。

线上地址：https://context-translator-41232.app.workbuddy.host/?sharecode=CNR3EMSLA3
使用教程：线上地址后加 `guide.html`（同 sharecode）

## 文件

| 文件 | 说明 |
|---|---|
| `index.html` | 整个网页（单文件，内联 CSS/JS） |
| `corpus.js` | 内置语料库 |
| `guide.html` + `guide/` | 使用教程页与截图 |
| `tests/sim_user2.js` | 用户流程：key 测试、错误提示、生成结果、刷新保持 |
| `tests/sim_sync.js` | 云端表备份：自动保存、换设备恢复、合并、失败重试 |
| `tests/sim_github.js` | GitHub 私有仓库直连：Token、401/404、409 冲突合并 |
| `tests/sim_cloud_merge.js` | 双设备同一小时各改：先读合并再写，不互相覆盖 |
| `tests/backup_to_github.js` | 把云端表 `ct_backup` 镜像进 `context-translator-data`（需本机 SSH key） |
| `tests/shot_guide.js` | 用桩数据重截教程图 |

## 改完怎么测

```bash
# 在 web/ 目录起本地静态服务
python -m http.server 8123
# 另开终端，在 web/tests 下（需先把 playwright 装上：npm i playwright）
node sim_user2.js        # 11 项
node sim_sync.js         # 22 项
node sim_github.js       # 19 项
node sim_cloud_merge.js  # 7 项
```

测试用 Playwright 拦截云 SDK 和 GitHub API，不碰线上真实数据。

## 数据流

1. 浏览器本机 `localStorage`（实时；`ct_people_shadow` 是影子副本）
2. 云端表 `ct_backup`（约 1 秒后；网页与 APK 共用，写入前先读并合并）
3. GitHub 私有仓库 `dasein-chao/context-translator-data`（每小时由定时任务镜像；或填 Token 后实时直写）

API Key / GitHub Token 不进任何备份。
