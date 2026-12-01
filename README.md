# DidiBikeReturn（滴滴青桔 · 短信自动还车助手）

一款极简轻量（约 60 KB，零第三方依赖）的 Android 工具，专门解决**忘记还滴滴青桔共享单车导致超时扣费**的问题。

只要检测到滴滴青桔发来的「还车提醒」短信（`【滴滴青桔】还车提醒：检测到您的车辆已静止较长时间但未还车，目前仍在计费...`），程序会自动打开滴滴出行进入青桔骑行页，稳定等待后点击底部 **「还车」** 按钮完成结单，并在异常时第一时间发通知提醒。

项目同时提供 **KernelSU 零常驻模式（已 Root 手机）** 与 **纯免 Root 通用版（普通各品牌安卓机开箱即用）**。

---

## 核心特性

- **双形态架构，各取所需**：
  - **KernelSU 零常驻模式（`DidiBikeReturn-Full.apk` + `didibikereturn-kernelsu-module.zip`）**：由内核态 `busybox inotifyd` 阻塞监听系统短信数据库（实测物理内存约 384 KB，CPU 0%，零轮询）。平时**零 App 进程、零常驻无障碍、零保活通知**；命中提醒后按需动态开启无障碍并拉起青桔页，结束后 2 秒自动摘除临时无障碍，彻底回归零常驻。
  - **纯免 Root 通用版（`DidiBikeReturn-NoRoot.apk`）**：编译期彻底剔除所有 `su` 调用，自动隐藏 Root 选项，通过「通知读取 + 短信隐私隐藏自动回查 + 无障碍服务」独立运行，适合发给不同品牌的未 Root 朋友直接安装。
- **锁屏友好体验（3 秒可取消防误还）**：
  - 亮屏已解锁时立即执行自动还车；
  - 锁屏/息屏时触发闹钟级响铃与震动强提醒，用户解锁后弹出 **3 秒可取消倒计时卡片**（3 秒内可点「取消还车」中止，3 秒后默认自动还车）。
- **稳健点击策略（防秒点 + 周期补点）**：
  - 实时读取物理全屏尺寸，彻底过滤屏外横向轮播幽灵节点；
  - 进青桔页后稳定观察 3.5 秒，避免 0.5 秒“扫码用车”骨架屏误判；
  - 命中【还车】后缓冲 **3 秒**（定位中自动顺延至 6 秒），随后每 **3 秒周期补点**（遇到“正在关锁/结算中”自动暂停不打断），直至确认还车成功。
- **全面报错与已还车自动停服**：
  - 覆盖未安装滴滴、断网、已还车（通知「青桔单车已归还，无需操作」并自动停服）、滴滴未登录、隐私协议弹窗、定位失败、禁停区/调度费、蓝牙/关锁异常、页面加载失败及分阶段超时精准提示。
- **跨品牌适配与脱敏诊断**：
  - 自动按 `Build.MANUFACTURER` 生成小米/Redmi、华为、荣耀、OPPO/一加/真我、vivo/iQOO、三星及原生 Android 专属保活与受限设置指引；
  - 免 Root 模式支持悬浮窗权限引导（豁免 Android 14+ 后台弹窗限制 BAL）与高优先级行动通知兜底；
  - 内置一键「复制诊断」，导出不含手机号与位置信息的脱敏快照方便远程排障。

---

## 下载与安装（Releases）

前往 [GitHub Releases](https://github.com/th-1056/DidiBikeReturn/releases/latest) 按你的设备类型下载：

### 1. 普通未 Root 手机（跨品牌通用）
1. 下载并安装 **`DidiBikeReturn-NoRoot.apk`**。
2. 打开「青桔自动还车」，按主界面权限列表依次开启：
   - **通知读取权限（必备）**
   - **无障碍服务（必备）** — Android 13+ 侧载应用若提示“受限设置”，先进入「应用信息 → 右上角 ⋮ → 允许受限设置」再返回开启。
   - **悬浮窗防拦截 / 忽略电池优化 / 短信读取（推荐）** — 防止解锁自动弹窗被系统拦截以及国产 ROM 隐私折叠短信正文。
3. 点击页面中的 **「后台与受限设置指引」** 完成对应品牌的自启动配置。
4. 点击 **「模拟收到还车短信」** 走一遍全流程测试。

### 2. 已 Root 手机（KernelSU / SukiSU Ultra / KernelSU Next / APatch / Magisk 零常驻）
1. 下载并安装 **`DidiBikeReturn-Full.apk`**。
2. 下载 **`didibikereturn-kernelsu-module.zip`**（也可以在 App 的「KernelSU 模式 → KernelSU 监听模块」直接点按钮跳转 Releases 下载），在 KernelSU / SukiSU / APatch / Magisk 管理器中直接刷入并重启手机（包内已包含 `customize.sh` 自动赋权与标准 `META-INF` 引导）。
3. 打开 App 确认顶部处于 **「KernelSU 模式」**，平时无需开启常驻通知监听和无障碍，也无需挂任何保活通知。

---

## 工作流程概览

```mermaid
flowchart TD
    A["收到短信 / 通知"] --> B{"匹配青桔还车提醒?"}
    B -- 否 --> Z["忽略"]
    B -- 是 --> C{"前置检查: 已装滴滴 & 联网?"}
    C -- 否 --> E1["发报错通知并停止"]
    C -- 是 --> D{"当前是否锁屏?"}
    D -- 锁屏中 --> L1["闹钟强响铃 + 震动提醒"]
    L1 --> L2["解锁后弹出 3 秒可取消倒计时"]
    L2 -- "点击取消" --> E2["中止任务并自动回收"]
    L2 -- "3秒到期 / 立即还车" --> R1
    D -- 已解锁 --> R1["拉起滴滴进入青桔页"]
    R1 --> R2["过滤屏外节点 / 关闭营销弹窗"]
    R2 --> R3{"页面状态识别"}
    R3 -- "定位/禁停/蓝牙/未登录等异常" --> E3["发具体报错通知并停止"]
    R3 -- "稳定3.5秒显示扫码用车" --> E4["发「单车已归还」通知并停服"]
    R3 -- "命中【还车】按钮" --> R4["缓冲3秒点击 + 每3秒周期补点"]
    R4 --> R5["确认【还车成功】发通知并自动回收"]
```

---

## 本地构建与测试

本项目无 Gradle 依赖，纯标准 Android Framework API（`minSdk 29` / `targetSdk 35`），仅需 JDK 11+ 与 Android SDK Build-Tools，几秒钟即可完成全部单元测试、双版 APK 编译签名与 KernelSU 模块打包。

### Windows (PowerShell)
```powershell
# 运行 16 项纯 Java 逻辑回归测试 + 构建双版 APK + 打包 KernelSU 模块 ZIP
pwsh -File scripts/build.ps1 -Flavor all
```

### Linux / macOS / CI (Bash)
```bash
export ANDROID_HOME=/path/to/android-sdk
bash scripts/build.sh all
```

构建产物位于 `build/`（已被 `.gitignore` 忽略）：
- `build/DidiBikeReturn-Full.apk`
- `build/DidiBikeReturn-NoRoot.apk`
- `build/didibikereturn-kernelsu-module.zip`

---

## 目录结构

```text
DidiBikeReturn/
├── .github/workflows/build.yml           # GitHub Actions 自动测试、构建与 Tag Release
├── app/
│   ├── src/main/
│   │   ├── AndroidManifest.xml           # 包名 th1056.didibikereturn
│   │   ├── java/th1056/didibikereturn/   # 核心源码（无障碍状态机、跨品牌适配、锁屏与3秒倒计时）
│   │   └── res/                          # 图标、文案与无障碍配置
│   └── tests/RunLogicTests.java          # 零依赖纯 Java 核心逻辑回归测试（16 项）
├── kernelsu-module/
│   └── didibikereturn-watcher/           # KernelSU 事件驱动（inotifyd）零常驻模块
├── scripts/
│   ├── build.ps1 / build.sh              # Windows / Linux 通用双风味构建脚本
│   ├── install_kernelsu.ps1              # ADB 一键热部署（Root 零常驻）
│   └── rollback_kernelsu.ps1             # 一键回滚与清理脚本
├── LICENSE                               # MIT License
└── README.md
```

---

## 注意事项与免责声明

- 本工具目前仅适配通过 **滴滴出行 App（`com.sdu.didi.psnger`）** 扫码骑行的青桔电子锁单车，不支持微信/支付宝小程序订单或需要人工物理拨锁的旧款机械锁车辆。
- 如滴滴青桔改版修改了按钮文案，可在 App 内 **「权限与规则 → 还车按钮识别规则」** 在线增改候选词，无需重新编译。
- 本项目仅供个人学习研究与防止忘记还车自用，所有自动化点击均严格在用户本机执行，不收集、不上传任何个人隐私或短信数据。使用过程中请仍留意停车规范与扣费通知。
