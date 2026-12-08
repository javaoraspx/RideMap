# RideMap 骑行地图（Android）

基于高德地图 SDK 的骑行地图 App：搜索目的地 → 规划骑行路线 → 导航 → 记录速度/时间/里程/轨迹，右上角缩略图显示全程路线。

- 包名：`com.hello.ridemap`
- 编译方式：**GitHub Actions 云端编译**，本地不编译
- 需求文档：[docs/REQUIREMENTS.md](docs/REQUIREMENTS.md)

---

## 一、高德 Key（在 App 设置页填写，APK 不含 Key）

安装后首次打开会引导进入**设置页**填写高德 Key。设置页同时显示**包名**和**发布版 SHA1**，可一键复制，直接用于高德开放平台（https://console.amap.com）申请 Key：

| 字段 | 值（设置页内可直接复制） |
|---|---|
| Package | `com.hello.ridemap` |
| 发布版 SHA1 | 由当前安装包的签名证书实时计算 |

申请时需勾选服务：**Android 平台 SDK**（地图/定位/搜索）。保存 Key 后重启生效，Key 仅存在本机，不再编进 APK。

---

## 二、配置 GitHub Secrets

进入仓库 **Settings → Secrets and variables → Actions → New repository secret**，添加：

| Secret 名称 | 值 | 说明 |
|---|---|---|
| `KEYSTORE_BASE64` | 见下方命令生成 | 必填，用于 release 签名 |
| `KEYSTORE_PASSWORD` | 见 `keys/keystore-info.txt`（本地） | 签名库密码 |
| `KEY_ALIAS` | `ridemap` | 签名别名 |
| `KEY_PASSWORD` | 见 `keys/keystore-info.txt`（本地） | 签名密码 |

> 高德 Key 不再作为 Secret，改在 App 设置页填写。旧的 `AMAP_KEY` Secret 可删除。

生成 `KEYSTORE_BASE64`（在你本地项目根目录执行，勿提交生成物）：

```bash
base64 -w0 keys/ridemap-release.jks
```

> 注意：`keys/` 已在 `.gitignore` 中，**不要**把 keystore 或密码提交到仓库。

---

## 三、触发编译

1. 把代码推送到 `main` 分支。
2. 打开仓库 **Actions** 页 → 选择 **Build RideMap APK** → **Run workflow**。
3. 编译完成后有两处可拿 APK：
   - **Releases 页**：自动创建 `v1.0.<构建号>` 的 Release，APK 直接挂在下面（App 内「检查更新」读取的就是这里）。
   - **Artifacts**：本次运行的 `ridemap-release`。

前期仅支持手动触发，不会因 push 自动编译，节省 Actions 资源。

### 仓库需设为 Public（检查更新依赖此项）

App 的「检查更新」会匿名访问本仓库的 Releases API 与 APK 直链。**私有仓库匿名访问会被拒绝**，因此需到 **Settings → General → Danger Zone → Change repository visibility → Public**。高德 Key 与签名密码都在 Secrets 中，公开仓库不会泄露它们。

---

## 四、检查更新

- 主界面右侧面板的「检查更新」按钮：仅请求 GitHub Releases API（几 KB）比对版本号，**不下载 APK**。
- 若发现新版本，弹窗显示版本与更新说明，点「下载并安装」后用系统下载器下载 APK，完成后点通知栏提示安装。
- 首次安装需允许「安装未知来源应用」，App 会引导到系统设置页。
- 版本命名规则：`v1.0.<构建号>`，App 的 versionName 与 Release tag 一致（均取构建号），版本号更大者视为更新。
- 仅保留 `arm64-v8a` 架构（现代真机均支持），APK 体积较双架构明显减小。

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
