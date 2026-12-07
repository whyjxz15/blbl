# blbl-android

一个第三方哔哩哔哩安卓 App，支持触摸、遥控，适用于平板、TV、车机等设备。

## 关于本仓库

本仓库 fork 自 [cat3399/blbl](https://github.com/cat3399/blbl)，在上游 `main` 的基础上，把多个衍生项目里的功能合并进来。

- 合并清单（按功能）：[merge-plan/by-feature.md](./merge-plan/by-feature.md)
- 合并清单（按来源）：[merge-plan/by-source.md](./merge-plan/by-source.md)
- 遥控按键（按界面，Wiki）：[遥控按键-按界面](https://github.com/whyjxz15/blbl/wiki/遥控按键-按界面)
- 遥控按键（按按键，Wiki）：[遥控按键-按按键](https://github.com/whyjxz15/blbl/wiki/遥控按键-按按键)

合并工作还在进行中，下面「界面预览」「功能概览」描述的是上游现有的功能，合并进来的功能以清单为准。

系统版本：目前最低支持安卓 5（minSdk 21）；合并后最低版本不会高于安卓 6（minSdk 23）。


## 界面预览

**推荐页**
![推荐页](./example-pic/推荐页.png)

**分类页**
![分类页](./example-pic/分类页.png)

**动态页**
![动态页](./example-pic/动态页.png)

**直播页**
![直播页](./example-pic/直播页.png)

**我的页**
![我的页](./example-pic/我的页.png)

**搜索页**
![搜索页](./example-pic/搜索页.png)

**追番**
![追番](./example-pic/追番.png)

**视频播放页**
![视频播放页](./example-pic/视频播放页.png)

## 功能概览

- 侧边栏导航：搜索 / 推荐 / 分类 / 动态 / 直播 / 我的
- 首页 tab：推荐 / 热门 / 每周必看（含推荐语与历史期数）/ 追番 / 追剧
- 扫码登录入口
- 视频播放：Media3(ExoPlayer)，支持分辨率/编码/倍速/字幕/弹幕等设置
- 设置页：播放与弹幕偏好等

### 本仓库新增

不是从衍生项目搬来、本仓库自己加的改动。涉及遥控器按键的，同时写在 Wiki 的[遥控按键（按界面）](https://github.com/whyjxz15/blbl/wiki/遥控按键-按界面)、[遥控按键（按按键）](https://github.com/whyjxz15/blbl/wiki/遥控按键-按按键)两页。

| 改动 | 状态 | 说明 |
|---|---|---|
| 频道键切换视频 | 已定，还没做 | 播放页里，频道加键 = 上一曲键的功能，频道减键 = 下一曲键的功能（按播放模式播上一个 / 下一个）。上一曲、下一曲键照旧。「自定义播放快捷键」给频道键设了动作的，以快捷键为准 |
| 字幕键开关字幕 | 已定，还没做 | 播放页里按字幕键 = 打开 / 关闭字幕，和控制栏上的字幕按钮一样 |
| 停止键暂停 | 已定，还没做 | 播放页里按停止键 = 暂停。只暂停，再按一次也不会恢复播放 |
| 官方片头片尾跳过单独开关，默认开 | 已完成 | 播放设置 → 跳过片头片尾（仅番剧），单独控制按 B 站官方标记（Web `clip_info_list` 与 App `clip_info`）跳过片头片尾，默认开，不再跟「空降助手」总开关绑在一起（来自清单第 36 项，y3881811 原来只有设置项、没接到播放器上，默认值和单独控制是我们定的） |
| 去掉上传日志 | 已完成 | 设置里去掉「上传日志」（原来发到上游作者的服务器 `upload.cat3399.top`），导出日志和局域网日志照常保留；闪退后的提示改成「导出日志，再到「问题反馈」提交」 |
| 另出 clone 版 | 已完成 | 每次出包除了 applicationId 为 `blbl.cat3399` 的版本，再出一个 `blbl.cat3399.clone` 的版本，能和上游官方版同时装；clone 版也同时出 debug 包和普通包，文件名中间带「-clone-」，Releases 页面里也一样；桌面上的名字不改 |
| 空降助手用户ID可以改 | 已完成 | 播放设置 → 空降助手服务器地址 下面新增「空降助手用户ID」，显示当前编号（提交空降片段时附带的那个），点开可手动填写（至少 30 位，只能是英文字母和数字），也可按「随机」换一个；写法参照 PiliPlus |
| 默认设置按你的习惯改 | 已完成 | 弹幕不透明度 45%、弹幕字体大小 24、播放器设置应用到全局 开、播放前打开详情页 开、字幕底部间距 2%、每行卡片数量 3、动态页每行卡片数量 2、动态页小红点 开、关注列表排序 最近访问（上游依次是 100%、18、关、关、16%、4、3、关、关注时间）。只影响没改过这几项的；已经手动设过的保持原样。来源项目改了这几项默认值的，搬的时候不照搬 |
| 「OSD」改叫「控制栏」 | 已完成 | 设置里「下键呼出OSD后焦点」改为「下键呼出控制栏后的焦点」，「全屏下切换播放状态是否弹出OSD」改为「全屏下暂停/继续时弹出控制栏」，自定义快捷键里「呼出 OSD」改为「呼出控制栏」；Wiki 遥控按键页同步改了 |
| 修复：安卓 6 上 App 内更新提示「解析包失败」 | 已完成 | 安卓 7 以下安装器要从 App 的缓存目录读安装包，原来只把文件设成可读、目录不让进，安装器读不到。改成目录也允许读取。CI 出包时再按安卓 5.0 核对签名（安卓 7 以下只认旧式 v1 签名） |
| 检查更新同时查接口和镜像 | 已完成 | 国内镜像只转发 GitHub 上的文件、不转发 GitHub 接口，所以检查更新时直连 GitHub 接口，同时经各镜像读正式版里附带的版本清单 `releases.json`，谁先通用谁（来自清单第 60 项，bswy311 原来查的是 CHANGELOG 文件） |
| IjkPlayer 插件改从本仓库下载 | 已完成 | 依次尝试：本仓库 Releases（先找和本机版本同号的正式版，再找最新的，都经国内镜像）→ 上游作者的服务器 → 上游作者的 IjkPlayer 发布页（cat3399/ijkplayer 的 `k0.8.9-beta-260719151458`，和仓库里的 aar 完全相同）；下载后核对 sha256（以仓库里的 aar 为准），不符就换下一个来源。每次发正式版在 Releases 里同时放 4 种 ABI 的插件压缩包。之前没核对过的插件会重新下载一次 |
| 关于应用：上游群号写明是上游的，加本仓库反馈入口 | 已完成 | 设置「关于应用」里的「QQ交流群」改名「上游QQ交流群」，群号不变，说明写「上游作者的交流群，合并版的问题请到「问题反馈」」；新增「问题反馈」，指向本仓库 GitHub 的问题反馈页面（https://github.com/whyjxz15/blbl/issues），能打开链接、复制地址，和「项目地址」一样 |
| 空降助手请求的来源地址改成本仓库 | 已完成 | 向空降助手服务器（默认 `bsbsb.top`）发请求时附带的来源地址（Origin、Referer）从上游项目地址改成 https://github.com/whyjxz15/blbl ，只是标明请求来自合并版，数据仍从原服务器获取（bnbn、xmbl4399、y3881811 也是这样改的） |
| 编译和单元测试 | 已完成 | 每次推送自动编译、跑全部单元测试；每 5 次 Actions 运行自动出一次试装包，也可手动或带「[出包]」提前出包，见下面「GitHub Actions」 |
| 固定签名 | 已完成 | 两个包用同一个签名，能互相覆盖安装；和上游签名不同，装过上游版本的要先卸载 |

## 技术栈

- Kotlin + AndroidX + ViewBinding
- Media3(ExoPlayer)/[Ijkplayer](https://github.com/cat3399/ijkplayer)
- OkHttp
- Protobuf-lite
- Material / RecyclerView / ViewPager2

## 构建

环境要求：JDK 17，Android SDK（compileSdk 36）。

调试包：

```
./gradlew assembleDebug
```

发布包（已开启 R8 混淆 + 资源压缩）：

```
./gradlew assembleRelease
```

可选版本参数（本地或 CI）：

```
./gradlew assembleRelease -PversionName=0.1.1 -PversionCode=2
```

## 应用内检查更新

> 安装包在本仓库的 [Releases](https://github.com/whyjxz15/blbl/releases) 下载：默认装普通包 `blbl-版本号-release.apk`；想和上游官方版同时装，装带「-clone-」的。签名和上游不同，装过上游版本又不用 clone 版的，要先卸载。App 内的检查更新查的也是这里（[合并清单](merge-plan/by-feature.md)第 69、60 项）。

## GitHub Actions

**编译和单元测试**（本仓库新增）：每次推送自动运行，编译普通包（release）和 debug 包，再跑全部单元测试。每 5 次 Actions 运行自动出一次试装包（中断或失败后后续运行继续尝试，直到 4 个 APK 全部上传成功）；推送的最后一个提交说明里带「[出包]」（或在 Actions 页面手动运行）时也可提前出试装包：普通版和 clone 版（applicationId `blbl.cat3399.clone`，能和上游官方版同时装）各出普通包和 debug 包，一共 4 个，在该次运行页面的 Artifacts 里，下载到的直接是安装包，文件名见下，不发布 Release。带「[发布]」时出同样 4 个包，测试全部通过后在本仓库 Releases 发正式版，附 4 种 ABI 的 IjkPlayer 插件压缩包和版本清单 `releases.json`。文件名为 `blbl-版本号-[clone-]release/debug.apk`，版本号为 `0.1.29-merge.统一 Actions 编号`。所有包都用同一把自用签名密钥签名，密钥只存在本仓库的 Actions secrets 里、不放进仓库，可以直接覆盖升级、互相切换不丢数据；没配密钥时只编译和测试、不出包。和上游签名不同，装过上游版本的要先卸载。

**同步 Wiki**（本仓库新增）：监听任意分支上 `wiki/**` 及工作流自身的推送（也支持在 Actions 页面手动触发），将仓库 `wiki/` 目录下的页面增量覆盖同步到 GitHub Wiki（`blbl.wiki.git` 的 `master` 分支，不删除 Wiki 里已有但本地未包含的文件）。

以下是上游原有的工作流，都需要手动触发（workflow_dispatch）：

- Android Debug：编译调试包，需输入 `version_name`
- Android Release：编译发布包，需输入 `version_name`，还需要签名 Secrets
- Android API19 Release：给上游 `blbl-api19` 分支用的（调用 `assembleKitkatRelease`），在 `main` 上无法使用
- Publish IjkPlayer Kernel：发布 IjkPlayer 内核

发布包想用自己的正式签名，需要在仓库 Secrets 中配置（没配置时自动改用上面的固定签名）：

- `RELEASE_KEYSTORE_BASE64`
- `RELEASE_STORE_PASSWORD`
- `RELEASE_KEY_ALIAS`
- `RELEASE_KEY_PASSWORD`

另外，各工作流还有一步「上传到 Cloudflare R2」（`R2_ACCESS_KEY_ID`、`R2_SECRET_ACCESS_KEY`、`R2_ACCOUNT_ID`、`R2_BUCKET`、`R2_PREFIX`），这是上游的发布渠道。没配置这些变量时会自动跳过，不影响编译。

## 感谢

- https://github.com/SocialSisterYi/bilibili-API-collect B站API收集整理
- https://github.com/xiaye13579/BBLL 优秀的页面设计和操作逻辑，本项目绝大部分页面和操作逻辑都是抄袭BBLL🥰
- https://github.com/bggRGjQaUbCoE/PiliPlus 部分关键功能参考了Piliplus的逻辑
- https://github.com/debugly/ijkplayer 感谢debugly大佬移植的ijkplayer
- 开源第三方B站客户端
- 群友们的详细测试与反馈

本仓库合并的功能来自以下项目，具体每项功能的来源见 [合并清单（按来源）](./merge-plan/by-source.md)：

- https://github.com/cat3399/blbl 上游项目，本仓库的基础代码
- https://github.com/y3881811-oss/blbl-new
- https://github.com/bswy311/blbl
- https://github.com/inertia922/bnbn
- https://github.com/zzz7271/blbl
- https://github.com/lihuom/blbl
- https://github.com/aj760/XingBili
- https://github.com/MyMaskKing/blbl-up
- https://github.com/hanjintao1996/blbl
- https://github.com/xiangagou163/blbl
- https://github.com/juning98/blbl
- https://github.com/sdy-17/blbl
- https://github.com/jadylc/blbl
- https://github.com/xmbl4399/blbl-Bangumi
- https://github.com/Adonis511/blbl
- https://github.com/souno-io/blbl
- https://github.com/Bais233/blbl

## 免责声明

> 不得利用本项目进行任何非法活动。 不得干扰B站的正常运营。 不得传播恶意软件或病毒。 此外，为降低法律风险

1. 🚫禁止在官方平台（b站）及官方账号区域（如b站微博评论区）宣传本项目
2. 🚫禁止在微信公众号平台宣传本项目
3. 🚫禁止利用本项目牟利，本项目无任何盈利行为，第三方盈利与本项目无关

上游代码都是codex写的，如有问题请联系https://openai.com/ 😤

本仓库的合并工作由 Arena.ai 的 Agent 完成。
