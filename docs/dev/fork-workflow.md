# 本 Fork 的开发、发布与版本控制流程

本仓库是 `HapeLee/legado-with-MD3` 的个人 Fork（`wuaisaber/legado-with-MD3`），应用内更新检查、关于页链接和更新清单都只指向本 Fork。本文约定从 Issue 到 Release 的完整流程。

## 1. 仓库拓扑

| 远端 | 地址 | 用途 |
|---|---|---|
| `origin` | `https://github.com/wuaisaber/legado-with-MD3.git` | 本 Fork，日常 push / PR / Release |
| `upstream` | `https://github.com/HapeLee/legado-with-MD3.git` | 上游，只读，用于同步 |

首次配置或检查：

```bash
git remote -v
git fetch origin --tags
git fetch origin update-manifests:refs/remotes/origin/update-manifests
git switch main
git branch --set-upstream-to=origin/main main
```

## 2. 分支模型

采用 trunk-based（GitHub Flow）：`main` 始终可发布，所有改动走短分支 + PR。

| 分支/标签 | 用途 | 生命周期 |
|---|---|---|
| `main` | 唯一主干，受保护 | 永久 |
| `feat/<issue>-<slug>` | 新功能 | 合并后删除 |
| `fix/<issue>-<slug>` | 缺陷修复 | 合并后删除 |
| `hotfix/<version>-<slug>` | 线上紧急修复（从发布 tag 切） | 发布后删除 |
| `chore/<slug>` | 构建、文档、依赖、同步上游 | 合并后删除 |
| `update-manifests` | 应用更新清单（`official.json`） | 发布流程专用，禁止手工合并 |
| tag `3.26.x-custom` | 版本锚点 | 永久，不移动 |

## 3. Issue 与 PR

1. 先开 Issue（Bug / Feature / 维护任务），写清背景与验收标准，归入 Milestone（如 `3.26.36-custom`）。
2. 从最新 `main` 切分支：`git switch -c fix/12-brightness-follow-system`。
3. 小步 commit，使用 Conventional Commits：`fix(reader): ...`、`feat(search): ...`、`chore(release): ...`；提交说明写“为什么”，关联 `Fixes #12`。
4. push 分支后开 PR（可先 Draft）；按 `.github/PULL_REQUEST_TEMPLATE.md` 填写验证与风险。
5. 合并前要求：`fast-checks` 通过、无冲突、对话已解决、无无关文件；使用 **Squash and merge**，合并后删除分支并同步本地 `main`。

## 4. 上游同步

每周或每次发布前执行一次：

```bash
git fetch upstream main
git switch main && git pull --ff-only origin main
git switch -c chore/sync-upstream-$(date +%Y%m%d)
git merge upstream/main
# 解决冲突 -> 编译/单测 -> 提交 -> push -> 开 PR
```

- 已发布的 `main` 不 rebase、不重写历史；同步类 PR 可用 Merge commit 保留上游历史。
- 冲突高发文件：`ReadBookController.kt`、`ReadBook.kt`、`SearchContent*.kt`、`MangaReaderRouteScreen.kt`、`strings.xml`。
- 同步后确认：
  - `AppUpdateGitHub.repoPath` 仍是 `wuaisaber/legado-with-MD3`；
  - `update-manifests` 分支仍指向本 Fork，没有出现 `beta.json`；
  - Fork 的既有改动（翻页重影、搜索替换与规则重载、亮度跟随系统、按钮对齐）没有丢失；
  - 上游版本号超过我们时，下一个版本号必须同时大于两者（如上游 `3.26.40`，下一个发 `3.26.41-custom`）。

## 5. 版本号与发布

| 项 | 规则 | 示例 |
|---|---|---|
| versionName | `3.26.<patch>-custom`，每次发布 patch 递增 | `3.26.36-custom` |
| versionCode | `100000 + 发布序号`，严格递增 | `100002` |
| tag | 与 versionName 完全一致 | `3.26.36-custom` |
| 签名 | 始终同一 keystore，证书 SHA-256 固定 | 见 `scripts/fork_tools.py` |

> `-custom` 在 SemVer 中属于预发布后缀，数字 patch 必须递增；`3.26.36-custom > 3.26.35-custom`。

发布步骤：

1. 确认 `main` 通过检查，Milestone 内 Issue 已关闭。
2. 设置版本环境变量并构建（签名密码从密码管理器或环境变量读取，不写入仓库）：

   ```bash
   export APP_VERSION_NAME=3.26.36-custom
   export COMMIT_NUMBER=90002   # versionCode = 100002
   ./gradlew.bat :app:testAppCoreDebugUnitTest
   ./gradlew.bat :app:assembleAppCoreRelease \
     -PRELEASE_STORE_FILE="$RELEASE_STORE_FILE" \
     -PRELEASE_STORE_PASSWORD="$RELEASE_STORE_PASSWORD" \
     -PRELEASE_KEY_ALIAS="$RELEASE_KEY_ALIAS" \
     -PRELEASE_KEY_PASSWORD="$RELEASE_KEY_PASSWORD"
   ```

3. 校验 APK 并整理资产：

   ```bash
   python scripts/fork_tools.py verify-apk \
     --apk app/build/outputs/apk/appCore/release/app-app-core-universal-release.apk \
     --expect-version 3.26.36-custom --expect-code 100002
   python scripts/fork_tools.py prepare-assets --version 3.26.36-custom
   ```

   输出目录 `build/release-assets/3.26.36-custom/` 内包含按更新器规范命名的三个 APK 与 `SHA256SUMS.txt`：
   - `legado-3.26.36-custom-core-arm64-v8a.apk`
   - `legado-3.26.36-custom-core-armeabi-v7a.apk`
   - `legado-3.26.36-custom-core-universal.apk`

4. 在 GitHub 创建 Release：tag `3.26.36-custom`，target `main`，非 prerelease，上传上述三个 APK（content-type 必须为 `application/vnd.android.package-archive`）。
5. 生成并提交更新清单：

   ```bash
   export GH_TOKEN=...   # 只放在当前终端，不写入仓库
   python scripts/fork_tools.py sync-manifest --tag 3.26.36-custom --apply --delete-beta
   ```

   默认不加 `--apply` 只做 dry-run 预览；脚本会校验资产命名、下载地址、MIME 和状态，再写入 `update-manifests` 分支的 `official.json`。
6. 验证：`/repos/wuaisaber/legado-with-MD3/releases/latest` 返回新版本；旧版本装机检查更新可提示并下载安装。

## 6. 回滚与 hotfix

- 清单错误：`git revert` 清单提交（或恢复上一版 `official.json`）后推送，让客户端回到旧版本。
- 安装包错误：保留旧 Release 资产，清单指回旧版本，修复后发 patch 版本；不要删除旧 Release 让清单变成死链。
- 紧急修复：

  ```bash
  git switch -c hotfix/3.26.37-<slug> 3.26.36-custom
  # 修复、测试、push、开 PR
  # 发布 3.26.37-custom 后，把修复 cherry-pick 回 main
  ```

## 7. 安全约定

- keystore、密码、token、`local.properties`、构建产物一律不进仓库；keystore 离线加密备份并记录证书指纹。
- `main` 与 `update-manifests` 禁止 force push；`update-manifests` 只能由发布流程更新。
- 上游继承的 `.github/workflows` 需在 GitHub Actions 中禁用，只保留本 Fork 自己的检查工作流（`Fork checks`）。
- `scripts/fork_tools.py check` 会检查：更新源与链接是否指向本 Fork、是否跟踪了密钥/本地配置/构建产物、`official.json` 是否合法且没有上游地址、分支中是否存在 `beta.json`。

## 8. 本地检查

```bash
python scripts/fork_tools.py check --require-manifest
```

GitHub Actions 的 `Fork checks` 工作流会在 PR 和 push 到 `main` 时运行同一脚本。Android 编译/单测目前依赖本机已配置的 JDK 21、JDK 25、Android SDK 37 与 UI fork 构建，暂由本地或后续 self-hosted runner 执行。
