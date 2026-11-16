# miui-light-enhance

小米背部灯环（`aw21024`）接管模块。目标：安装后由本模块全局接管背灯与通知灯，MIUI 不再能把灯断电。

当前阶段：**第 1 阶段，只读观测**（不改变任何行为）。

## 三阶段计划

| 阶段 | 内容 | 风险 |
|---|---|---|
| 1 | 在 system_server 中 hook 灯光调用链，只记录 | 极低（无副作用） |
| 2 | 拦截 `id ∈ {4,18,19,20}` 且 `color=0` 的请求，阻止断电 | 中 |
| 3 | 完整接管 + 灯效引擎 + 控制 UI | 中高 |

## 为什么在 system_server

- 灯光请求链：`HyperLightsService` → `LightsService.LightImpl.setLightLocked` → lights HAL → sysfs
- 只有 system_server 在链上，能真正拦截
- sysfs 节点属主 `system:system`，system_server 本身即可写，无需 root 守护进程

## 第 1 阶段的 hook 点

| 类 | 方法 | 观察内容 |
|---|---|---|
| `com.android.server.lights.LightsService$LightImpl` | `setLightLocked` | 灯 id、color、flashMode、时长、亮度模式 |
| `com.android.server.lights.HyperLightsService$LightImpl` | `realSetLightLocked` | 同上 + 优先级 |
| `android.hardware.light.ILights$Stub$Proxy` | `setLightState` | 到达 HAL 的最终请求（含 id） |

日志字段示例：

```
17:20:00.056 HyperLights id=4 prio=2 0=1 1=4294967295 2=0 3=39321600 4=39321600 5=0
17:20:00.057 LightsService id=4 0=4294967295 1=0 2=0 3=0 4=0
17:20:00.058 HAL id=4 color=-1 mode=0 on=0 off=0 bm=0
```

## 日志位置

按优先级尝试，取第一个可写的：

1. `/data/data/io.github.mangi.lightenhance/files/light_obs.log`
2. `/data/system/light/light_obs.log`
3. `/data/local/tmp/light_obs.log`

模块启动时会写入 `=== observer start ===` 与 `=== hooks installed ===`，可用于确认注入是否成功。

## 构建

```sh
sh module/build.sh         # 需要 JDK、d8、aapt2、apksigner
adb install -r build/etalight.apk
```

Xposed API 使用编译期桩（`module/stub/`），**不得打入 dex**，否则 LSPosed 侧接口校验失败后会静默跳过。

## 启用

LSPosed → 模块 → LightEnhance → 启用，作用域选择 **系统（android）**，然后重启设备（system_server 需要重启才能加载）。

## 回滚

- 停用：LSPosed 管理器中关闭模块，重启
- 强制：`pm uninstall io.github.mangi.lightenhance`
- 第 1 阶段无副作用，卸载即恢复原状
