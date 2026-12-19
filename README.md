# PartRadar（立创料盘雷达）

> **电子 DIY 扫码库存管理 + 嘉立创EDA专业版「扫料亮位号」+ 一键导出缺料采购单**
> 零服务器、纯本地运行、小白开箱即用（无需安装 Node.js / Python）。

## 核心功能

1. **扫料袋快速入库（立创商城 & 淘宝通用）**
   - 扫 **立创商城二维码**：零 OCR 误识，按精准编号 `Cxxxxx` 自动拉取立创官方标准参数（阻值/容值、精度、功率、封装、分类、品牌），点一下「直接入库」即可。
   - 扫 **淘宝/华强北无二维码料袋**：内置离线中文 OCR，自动提取型号、阻值/容值、封装、总数量，并支持随时点击「重识别」。
2. **嘉立创工程一键 BOM 对账 & 导出缺料采购单**
   - 直接读取电脑正在打开的嘉立创EDA专业版 PCB 全部器件，自动对比本地库存，标出「够用 / 不足 / 缺料」。
   - 支持按 **1 / 2 / 3 / 5 / 10 套板子** 自动计算补买数量，一键分享/保存 **立创商城 BOM 配单格式 CSV**（直接发微信转电脑导入立创下单）。
3. **手焊神器「扫一袋料 → 嘉立创画布瞬间亮位号」**
   - 手焊时拿起一袋元件一扫，电脑嘉立创EDA PCB 画布立刻高亮并缩放聚焦该料号要焊的所有位号（区分顶层/底层），焊完一键扣减库存（误点可随时撤销）。

---

## 小白三步上手（仅需 2 个文件）

从 `release/`（或 GitHub Releases）下载这 **2 个文件** 即可（嘉立创插件 `.eext` 已同时内置在 APK 和 `.exe` 里，无需额外找插件）：

- `PartRadar-v1.0.0.apk`（手机端）
- `PartRadar-Bridge.exe`（Windows 绿色单文件，仅 ~54 KB，**免装 Node.js、免管理员权限**）

### 第 1 步：手机安装 App
- 把 `PartRadar-v1.0.0.apk` 安装到 Android 手机即可先离线扫码盘点手头元器件。
- 如果只需要手机先拿插件发电脑，打开 App **「连接」页 → 点「分享插件 (.eext) 到电脑微信 / QQ」** 即可导出内置的 `lceda-part-radar.eext`。

### 第 2 步：电脑双击运行桥接程序 & 导入嘉立创插件
1. 双击运行 **`PartRadar-Bridge.exe`**（首次如遇 Windows 防火墙弹窗，勾选「专用网络」点允许），会自动打开浏览器控制台 `http://127.0.0.1:18920/`。
2. 点击网页左侧绿色按钮 **「📦 一键下载嘉立创EDA插件 (.eext)」**（无需传文件）。
3. 打开 **嘉立创EDA专业版** → 顶部菜单 **`高级` → `扩展管理器` → `导入扩展`**，选择刚下载的 `lceda-part-radar.eext`。
4. **关键一步**：在扩展管理器「已安装」列表中启用 **立创料盘雷达**，点击 **配置** → 勾选 **「允许外部交互」**。
5. 打开你的 **PCB 文档** → 点顶部菜单 **`立创料盘雷达` → `连接电脑桥接服务 (18920)`**（网页右上角变绿即连通）。

### 第 3 步：手机扫码配对，开始使用
- 确保手机和电脑在同一个 Wi-Fi 局域网（如果电脑有虚拟机网卡，在网页下拉框选一下 `192.168.x.x`）。
- 打开手机 App **「扫码」** 对准电脑网页上的**配对二维码**扫一下即绑定完成！

---

## 仓库目录结构（开发者）

```text
├── release/                     # 打包好的发布成品（PartRadar-Bridge.exe / PartRadar-v1.0.0.apk）
├── android-app/                 # 手机原生 Android App（Kotlin + Compose + Room + CameraX + ML Kit）
│   └── app/src/main/assets/     # 内置的 lceda-part-radar.eext 插件
├── lceda-extension/             # 嘉立创EDA专业版扩展插件源码与打包脚本
├── pc-bridge-native/            # Windows 免 Node.js 单文件桥接服务源码（C# / .NET Framework 4.x）
└── pc-bridge/                   # 跨平台 Node.js 版桥接服务（macOS / Linux 用户可用）
```

### 重新构建命令

- **重新打包嘉立创插件 `.eext`（会自动同步到 Android assets）**：
  ```powershell
  node lceda-extension\pack-eext.mjs
  ```
- **重新编译免 Node.js 的 `PartRadar-Bridge.exe`（自动内嵌最新 `.eext`）**：
  ```powershell
  pc-bridge-native\build-exe.bat
  ```
- **编译 Android APK 与运行单元测试**：
  ```powershell
  cd android-app
  .\gradlew.bat testDebugUnitTest assembleDebug
  ```

## License

MIT License
