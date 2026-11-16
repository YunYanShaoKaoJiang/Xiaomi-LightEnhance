# 第一阶段观测结果

数据来源：`/data/system/light/light_obs.log`（system_server 内采集，2026-11-16 17:52 起）。
采样时长约 8 分钟，928 行，含通知、音乐律动、充电等场景。

## 注入结论

```
LightObs: enter pkg=android proc=android
LightObs: hooks installed, log=/data/system/light/light_obs.log
```

三个 hook 全部安装成功：`LightsService$LightImpl`、`HyperLightsService$LightImpl`、`ILights$Stub$Proxy`。

模块日志写入 `/data/system/light/`：`/data/data/<包名>/files` 在 system_server 中不可写（目录未创建），已按预设回退。

## 关键发现：MIUI 虚拟灯 id 全部汇聚到平台灯 id 4

| 层 | 出现的 id |
|---|---|
| `HyperLightsService`（MIUI 场景层） | 3、4、18、19、20 |
| `LightsService`（平台层） | 3、4、18、19、20 |
| `ILights` HAL（真正下发） | **只有 3 和 4** |

即：MIUI 内部的 18（背灯）、19（音乐）、20（紧急）最终都以 **平台灯 id 4** 下发到 HAL；id 3 为电池灯，走同一条 HAL。

调用量（8 分钟）：

| id | 次数 | 说明 |
|---|---|---|
| 19 | 359 | 音乐律动，color 为灰度 ARGB（如 `0x24242424`） |
| 4 | 9 | 通知 |
| 3 | 5 | 电池 |
| 18 | 5 | 背灯场景（全部为 color=0，即熄灭） |
| 20 | 1 | 紧急 |

## 对第二阶段的意义

1. **只有一个拦截点**：`ILights$Stub$Proxy.setLightState`，判定 `id == 4` 即可覆盖背灯、通知、音乐、紧急全部场景；`id == 3` 放行（电池灯）
2. 不存在“绕过 Java 层直接调 HAL”的情况——HAL 层看到的 id 全部来自上层，集合更小
3. 拦截 `color=0` 的调用即可阻止 `hwen=0`，从而避免断电

## 已知的小问题

- HAL hook 的 `on/off` 字段读成 `null`：`HwLightState` 的字段名不是 `onMS/offMS`（应为 `flashOnMS/flashOffMS`），下一版修正
- 日志时间戳为 system_server 默认时区（UTC），与设备本地时间差 8 小时
