# 摸得到的曲线 · V0.3

面向盲人和低视力学生的 Android 折线图触听与助读系统前端。基于 [最终产品开发目标与验收大纲](docs/product-goals.md) 与 [数据契约 v1.0](docs/data-contract-v1.md)，在 V0.2 离线触听原型基础上升级实现多感官探索、误差与缺值表达、本地计算引擎以及端云协同问答回图。

## 协同开发文档

- [最终产品开发目标与验收大纲](docs/product-goals.md)定义功能范围、验收场景和开发顺序。
- [数据契约 v1.0](docs/data-contract-v1.md)定义图表结构、问答接口和回图定位规则。

## V0.3 新增能力

1. **三套示例图表切换**：
   - **月度成绩（精确）**：甲、乙两组一至五月精确成绩对比。
   - **早晚气温（图像估读）**：带 `bounds` 误差棒的估读数值，当周三与周五温差误差区间重叠时，明确提示“难以区分”并提供多个候选回图核对入口。
   - **实验波动（部分刻度模糊）**：中段数值标记为 `missing`，仍保留 `heightRatio` 连续走势触听与峰谷轻振反馈。
2. **多感官触听升级**：
   - 支持**一键播放整体走势**与**回图区间重听**，音高平滑随曲线升降，游标同步移动。
   - 经过局部峰值、局部谷值或两线交点时，提供短振动触觉提示（`VIBRATE`）与界面特征标签。
   - 双线比较模式在图上绘制两条曲线连接线与差值浮标（`Δ`），并在读数卡片中播报完整对比信息。
3. **v1.0 数据契约引擎与端云协同问答**：
   - 内置纯 Java 本地计算引擎（`lookup`、`compare`、`maximum`、`max_gap`、`decline` 与图表摘要生成）。
   - 支持右上角「离线模式 / 云端联调」配置后端服务地址，通过 `/api/v1/chart/intent` 与 `/api/v1/chart/explain` 联调；未配置或网络不可用时自动降级至离线中文解析与本地计算。
   - 所有有数据支撑的结论均提供**回图核对**按钮，单点跳转保留双线比较状态，区间结论高亮对应范围并可一键重听。

## 后续迭代规划

- V0.4：接入本地相册导入、相机拍摄引导（模糊/坐标轴残缺提示）与端侧图表识别管线，将识别结果直接输出为 `ChartContract.Chart` 供当前前端直接触听与问答。

## 构建与验证

用 Android Studio 打开本目录，安装 Android SDK Platform 35 和 Build-Tools 35.0.0，使用 JDK 17 或兼容的 Gradle JDK。

- **核心单元测试（Windows PowerShell）**：`powershell -ExecutionPolicy Bypass -File tools\test-core.ps1`
- **核心单元测试（Linux / macOS）**：`bash tools/test-core.sh`
- **Windows 构建 APK**：`gradlew.bat :app:assembleDebug`
- **Linux / macOS 构建 APK**：`./gradlew :app:assembleDebug`
- **GitHub Actions CI**：推送至 `main` 自动运行核心单元测试并构建 `app-debug.apk`。
