# Xiaomi-LightEnhance

在 `system_server` 里接管小米背部灯环（Awinic `aw21024`）的 LSPosed 模块，目标是让 MIUI 没法再随便把灯断电。

**当前只做到第 1 阶段：只读观测。** 它不拦截、不修改任何灯光请求，只把调用链录下来。

An LSPosed module that aims to take over the Xiaomi `aw21024` rear ring light from inside `system_server`. Stage 1 only: read-only tracing.

## 为什么在 system_server

灯光请求的链路是：

```
设置界面 → HyperLightsService → LightsService.LightImpl#setLightLocked
        → android.hardware.light.ILights HAL → vendor HAL → /sys/class/leds/aw21024_led/*
```

`system_server` 是这条链上唯一一个能同时看到上层意图和最终请求的位置。另外 sysfs 节点的属主是 `system:system`，system_server 本身就有写权限，不需要额外养一个 root 守护进程。

## 三阶段

| 阶段 | 做什么 | 状态 |
|---|---|---|
| 1 | hook 灯光链路，只记录 | 已完成 |
| 2 | 拦掉 `id == 4` 且 `color == 0` 的请求，阻止断电 | 待做 |
| 3 | 完整接管 + 灯效引擎 + 控制界面 | 待做 |

## 第 1 阶段发现了什么

8 分钟抓取，928 行，覆盖通知、音乐律动、充电三个场景。

**MIUI 内部那套虚拟灯 id，到 HAL 层全部收敛成平台 id 3 和 4。**

| 层 | 出现的 id |
|---|---|
| `HyperLightsService`（MIUI 场景层） | 3、4、18、19、20 |
| `LightsService`（平台层） | 3、4、18、19、20 |
| `ILights` HAL（真正下发到驱动） | **只有 3 和 4** |

也就是说：MIUI 的 18（背灯）、19（音乐律动）、20（紧急）最终都以**平台灯 id 4** 下发；id 3 是电池灯。

8 分钟内的调用次数：19 占 359 次（音乐律动，`color` 是灰度 ARGB，如 `0x24242424`），4 占 9 次，3 占 5 次，18 占 5 次（全部 `color=0`，即熄灭），20 占 1 次。

对第 2 阶段来说这很省事：**只需要一个拦截点**——`ILights$Stub$Proxy#setLightState`，判 `id == 4` 就能覆盖背灯、通知、音乐、紧急全部场景，`id == 3` 放行。另外 HAL 层看到的 id 集合比上层更小，说明没有绕过 Java 层直接调 HAL 的路径。

完整的统计和原始日志见 [`docs/OBSERVATION_RESULTS.md`](docs/OBSERVATION_RESULTS.md)。

## Hook 点

| 类 | 方法 | 记录 |
|---|---|---|
| `com.android.server.lights.LightsService$LightImpl` | `setLightLocked` | id、color、flashMode、时长、亮度模式 |
| `com.android.server.lights.HyperLightsService$LightImpl` | `realSetLightLocked` | 同上 + 优先级 |
| `android.hardware.light.ILights$Stub$Proxy` | `setLightState` | 到达 HAL 的最终请求 |

日志长这样：

```
17:20:00.056 HyperLights id=4 prio=2 0=1 1=4294967295 2=0 3=39321600 4=39321600 5=0
17:20:00.057 LightsService id=4 0=4294967295 1=0 2=0 3=0 4=0
17:20:00.058 HAL id=4 color=-1 mode=0 on=0 off=0 bm=0
```

输出路径按顺序取第一个能写的：`/data/data/io.github.mangi.lightenhance/files/light_obs.log` → `/data/system/light/light_obs.log` → `/data/local/tmp/light_obs.log`。实测 system_server 里 `files` 目录没被创建，会落到 `/data/system/light/`。

## 安装

预编译包见 [Releases](https://github.com/YunYanShaoKaoJiang/Xiaomi-LightEnhance/releases)。

1. 安装 APK，包名 `io.github.mangi.lightenhance`，版本 0.1。
2. LSPosed 里启用，作用域勾 **系统（`android`）**。
3. **重启设备**。system_server 是常驻进程，不重启不会重新加载模块。

## 构建

```sh
sh module/build.sh     # 需要 JDK、d8、aapt2、apksigner
adb install -r build/etalight.apk
```

Xposed API 用的是编译期桩（`module/stub/`），**不能打进 dex**，否则 LSPosed 侧接口校验不过，模块会被静默跳过。

## 已知问题

- HAL hook 里 `on` / `off` 两个字段读出来是 `null`。`HwLightState` 的字段名是 `flashOnMS` / `flashOffMS`，不是 `onMS` / `offMS`，下个版本修。
- 日志时间戳是 system_server 默认时区（UTC），比本地时间早 8 小时。
- 日志不轮转，长期开着会一直长，观测完记得停用。

## 相关

硬件侧的细节——`hwen` 总使能、`effect` 取值、寄存器指纹、写入延迟——在 [Xiaomi-AW21024-Notes](https://github.com/YunYanShaoKaoJiang/Xiaomi-AW21024-Notes) 里。

## 许可

MIT
