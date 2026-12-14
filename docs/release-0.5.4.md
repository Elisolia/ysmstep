# ysmstep 0.5.4 — 两拍落点可以自己调了

0.5.4 把「一步 = 半个周期」这个假设拆掉了：两次落脚可以不等距，面板里直接拖。
顺带修了首步抽动，并接上了 Presence Footsteps 的官方节拍接口（NeoForge）。

## 新增

- **两拍落点可调**：「周期与相位」卡片里的两条竖线（半步 / 一步）可以直接左右拖，
  松手自动保存；适合落地间隔不均匀的模型（例如 0.54s / 0.67s）。
- **触拍校准同时校准落点**：连点 4 下以上，除了周期，还按你点下去的相位把两个落点一起定下来。
- **Presence Footsteps 官方接口（NeoForge）**：PF 有 `FootstepTimingEvent` 时优先用它
  （平时取消、到拍点 `requestStep()`），旧版 PF 自动退回原来的 mixin 闸门，
  `/ysmstep status` 会显示 `[PF API]` 或 `[PF出声]`。

## 修正

- **首步抽动**：标记音和节拍器不再各用一套时钟——统一用周期相位；标记音只负责把
  两拍落点学成模型实际报点位置，相机相位全程连续。
- 面板试听的「触拍后静音」只静音、不冻相位（模型还在走，记下来的位置才准）。
- **HUD 关掉后不再弹标记音提示**；命令 / 按键的回执仍然显示。
- 起步相位对齐到动画循环起点，第一声不再跑偏。

## 安装

- Minecraft 1.21.1 / NeoForge 21.1+
- 下载 `ysmstep-0.5.4-neoforge.jar` 放进 `mods/`
- Fabric 端仍是 0.5.3（这次面板/落点改动没同步到 Fabric）

## 已知限制

- 周期与落点仍按模型逐个校准一次；YSM 2.6.5 不暴露动画时长
- 两拍落点、标记音驱动的相机相位，和其他相机类模组叠加的观感因人而异
- PF API 需要带 `FootstepTimingEvent` 的 PF 构建；Modrinth 上的 beta.1 还没有，会自动走 mixin

完整说明见 [README](https://github.com/Elisolia/ysmstep#readme)。
