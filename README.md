# RideMap 骑行地图（Android）

基于高德地图 SDK 的骑行地图 App：搜索目的地 → 规划骑行路线 → 导航 → 记录速度/时间/里程/轨迹，右上角缩略图显示全程路线。

- 包名：`com.hello.ridemap`
- 编译方式：**GitHub Actions 云端编译**，本地不编译
- 需求文档：[docs/REQUIREMENTS.md](docs/REQUIREMENTS.md)

---

## 一、申请高德 Key

在高德开放平台（https://console.amap.com）创建应用，添加 **Android 平台 SDK** Key：

| 字段 | 值 |
|---|---|
| Package | `com.hello.ridemap` |
| 发布版 SHA1 | `30:6D:3F:44:3E:6A:94:73:56:16:9D:F2:89:FE:67:A5:DD:F3:3B:D7` |

该 SHA1 来自本仓库约定的专用发布签名证书（见下方第三节）。

---

## 二、配置 GitHub Secrets

进入仓库 **Settings → Secrets and variables → Actions → New repository secret**，添加：

| Secret 名称 | 值 | 说明 |
|---|---|---|
| `AMAP_KEY` | 你在高德申请的 Key | 必填，否则地图无法显示 |
| `KEYSTORE_BASE64` | 见下方命令生成 | 必填，用于 release 签名 |
| `KEYSTORE_PASSWORD` | 见 `keys/keystore-info.txt`（本地） | 签名库密码 |
| `KEY_ALIAS` | `ridemap` | 签名别名 |
| `KEY_PASSWORD` | 见 `keys/keystore-info.txt`（本地） | 签名密码 |

生成 `KEYSTORE_BASE64`（在你本地项目根目录执行，勿提交生成物）：

```bash
base64 -w0 keys/ridemap-release.jks
```

> 注意：`keys/` 已在 `.gitignore` 中，**不要**把 keystore 或密码提交到仓库。

---

## 三、触发编译

1. 把代码推送到 `main` 分支。
2. 打开仓库 **Actions** 页 → 选择 **Build RideMap APK** → **Run workflow**。
3. 编译完成后，在本次运行的 Artifacts 中下载 `ridemap-release`，解压得到 APK。

前期仅支持手动触发，不会因 push 自动编译，节省 Actions 资源。

---

## 四、功能说明

- **搜索目的地**：顶部输入框输入名称 → 点击「搜索」→ 点击结果条目。
- **骑行导航**：选中目的地后自动规划骑行路线，主地图蓝色为规划路线，绿色为已骑行轨迹。
- **实时数据**：右侧面板显示速度（km/h）、骑行时间、里程（km）；底部显示当前转向引导与剩余距离。
- **全程预览**：右上角缩略图始终展示完整路线与当前位置。
- **历史记录**：点击「历史记录」查看过往骑行，可回看轨迹或删除。

---

## 五、本地开发（可选）

本地开发需要 Android SDK 与 JDK 17。在项目根目录创建 `local.properties`（不提交）：

```properties
sdk.dir=/你的/Android/SDK/路径
AMAP_KEY=你的高德Key
```

然后用 Android Studio 打开工程。本地编译不是交付流程的一部分。

---

## 六、已知限制

- 定位为 GPS/网络混合定位，室内或高楼密集区域精度会下降。
- 前台服务用于后台持续定位；部分国产 ROM 需手动允许后台运行与自启动。
- 里程按相邻定位点球面距离累加，已过滤精度差与异常跳点，但与专业码表可能存在少量误差。
