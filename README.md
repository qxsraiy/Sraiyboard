# Sraiyboard（展板）LSPosed 状态栏模块

展板 App（包名 `cn.xtay.sraiy.board`）同时作为独立 LSPosed 模块运行，在 ColorOS 16/17 状态栏摄像头挖孔左侧紧邻位置显示 Sraiy 对方状态，Sraiy 本体无需修改。

## 功能

- 对方亮屏时：持续显示对方当前前台 App 名称（如 微信、抖音、哔哩哔哩）
- 对方息屏时：显示「息屏」
- App 名称超过 4 个字：自动折叠为前 3 个字 + `...`（三个英文点，不滚动）
- 模块在 Sraiy 进程内自动同步展板 Companion API 所需的配对缓存，修复展板「发送魔法」「刷新定位」在 Sraiy 2.4.x+ 失效的问题（不改 Sraiy 本体）
- 文字颜色、上下基线、显隐状态跟随原生状态栏时钟/图标自动变化
- 无点击动作；不创建悬浮窗；不需要展板 App 后台常驻
- 保留原展板界面全部功能（电量、前台应用、网络、屏幕、位置、发送爱心、请求定位）

## 工作原理

- 模块使用 libxposed API 102，LSPosed 作用域：`com.android.systemui`、`cn.xtay.sraiy`
- SystemUI 进程：hook ColorOS 的 `PhoneStatusBarView.onFinishInflate`，注入状态栏子 View，按 `DisplayCutout` 计算挖孔左侧位置绘制文字
- Sraiy 进程：只观察 Sraiy 已发出的状态广播（`ACTION_STATUS_UPDATE` / `RESP_STATUS`）并转发给 SystemUI hook，不修改 Sraiy，也不读取 Sraiy 凭据
- 事件驱动：只在状态变化、时钟颜色/显隐变化或布局变化时刷新，无定时轮询

## 安装

1. 安装本仓库 Release 中的 APK
2. LSPosed 管理器启用「Sraiy展板」模块，作用域勾选系统界面（`com.android.systemui`）和 `cn.xtay.sraiy`
3. 重启 SystemUI 或重启手机
4. Sraiy 设置里关闭「悬浮助手」（只保留 1dp 保活点）即可；爱心动画仍由 Sraiy 原有逻辑正常显示

## 构建

要求 JDK 17+、Android SDK。正式包签名通过环境变量配置：

    SRAIYBOARD_KEYSTORE=路径到 keystore
    SRAIY_STORE_PASS=keystore 密码
    SRAIY_KEY_PASS=key 密码

    ./gradlew assembleRelease

Debug 测试包：`./gradlew assembleDebug`（debug 签名，不可与正式包互相覆盖）。
