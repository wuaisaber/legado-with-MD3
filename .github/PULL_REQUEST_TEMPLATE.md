## 关联 Issue

Fixes #

## 改了什么

<!-- 说明背景、方案和影响范围；一个 PR 只做一件事 -->

## 验证

<!-- 写明执行的命令与结果；界面改动附截图/录屏 -->

- 单测：
- 编译：
- 真机/模拟器：

## 风险与回滚

<!-- 可能影响的功能、需要回归的路径、出问题如何回滚 -->

## 自查

- [ ] 没有无关文件或纯格式化噪音
- [ ] 没有提交 keystore、密码、本地路径、构建产物
- [ ] 新增字符串已同步 `values` / `values-zh-rCN` / `values-zh-rHK` / `values-zh-rTW`
- [ ] 未改动更新源、签名配置或 `update-manifests` 分支（如改动已说明原因）
- [ ] 本地已运行 `python scripts/fork_tools.py check`
