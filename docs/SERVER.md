# 服务器能力与后续规划

服务器：`toi.teracloud.jp`（InfiniCLOUD，原 TeraCLOUD）。查阅日期：2026-12-27。
以下来自公开资料，没有用账户实测过。

## 支持的能力

| 能力 | 说明 | 应用现状 |
|---|---|---|
| WebDAV | Class 1、2；GET PUT PROPFIND PROPPATCH MKCOL COPY MOVE DELETE LOCK 等；Basic 认证，TLS 1.2 | 已使用 |
| 列目录 | 不支持 `Depth: infinity`，单次响应上限 100 MB | 已按逐层请求实现 |
| 上传 | 单文件无大小上限；不支持断点续传 | 失败整文件重传 |
| 快照 | 自动保留，每日快照最长约两周；只读目录 `.zfs/snapshot`；空间不足时自动删除 | 未用 |
| 图片缩略图 | GET 时带宽高参数，服务器返回缩小图；**公开页面没给参数名** | 下载原图 |
| REST API | 容量、用户信息、文件属性（含 EXIF 和媒体信息）、快照创建删除；需申请 API key | 未用 |
| 分享链接 | 网页版支持，可设访问短语；API 是否可用未确认（日文概览提到，接口细节未取到） | 无 |

两点注意：

- **免费账户两年不登录网站会被删除，数据不可恢复。** 用 WebDAV 应用访问不算登录。删除前约一个月会发邮件。付费账户不受影响。
- 删除的文件仍在快照里占空间，最长约两周后释放。

## 实测结果（2026-12-27）

| 项目 | 结果 |
|---|---|
| 快照 | 可访问，21 个（每日 + 每 3 小时） |
| 图片缩略图 | `?width=W&height=H`，保持比例；803 KB 的 JPG 缩到 1.4 KB。只实测了 JPG |
| 空间用量（WebDAV） | 不返回，只能走 REST API |
| 视频分段读取 | 支持（206） |
| 从快照恢复删除的文件 | 真机通过 |
| 竖拍照片的缩略图方向 | 正常 |
| 上传 | 真机通过（此前任务要求非 VPN 网络导致一直排队，v25 修复） |

## 规划

### 第 0 步：在应用里检测服务器（已完成）

设置页加"服务器检测"，只读，结果可复制（不含账号和密码）：

1. `/dav/.zfs/snapshot` 能否列出
2. 图片缩略图参数是否生效（比较返回大小）
3. PROPFIND 是否返回已用和可用空间
4. 视频是否返回 206（分段读取）

第 1 步做什么取决于结果。

### 第 1 步：不需要 API key（已完成；恢复和缩略图真机通过，登录提醒未到触发时间）

| 功能 | 依赖 | 不成立时 |
|---|---|---|
| 找回已删除文件：浏览快照，复制回原处，不覆盖同名文件 | 检测 1 | 提示去网页版恢复 |
| 图片缩略图用服务器缩小图，省流量、出图快 | 检测 2 | 维持现状 |
| 设置页显示空间用量 | 检测 3 | 实测不支持，已放到第 2 步 |
| 账户保活提醒：隔几个月提示登录网页版，一键打开 | 无 | |

### 第 2 步：需要 API key

在官网用[应用登记表](https://infini-cloud.net/en/clients_app_form.html)申请。

key 由使用者在应用的设置页填写，加密存在本机。**不写进仓库和安装包**，避免别人提取后冒用。

- 空间用量（`GET /v2/api/ba/dataset/(capacity)`）：代码已完成，待拿到 key 后实测
- 照片按拍摄时间排序、显示视频时长和分辨率（文件属性接口）
- 批量删除前自动建快照
- 应用内生成分享链接（接口确认可用后再做，之前只提供"打开网页版"）

### 不做

断点续传（服务器不支持）、OAuth2 登录（未公开）、`/v2/dav/`（官方称开发中）。

## 来源

- <https://infini-cloud.net/en/developer_webdav.html>
- <https://infini-cloud.net/en/developer_auth.html>
- <https://infini-cloud.net/en/developer_restapiv2.html>
- <https://infini-cloud.net/en/developer_restapiv2_aboutdataset.html>
- <https://infini-cloud.net/en/reference/index.html>
- <https://teracloud.jp/ja/developer_restapiv2.html>
- <https://infini-cloud.net/ja/support_guide_general_webdavcli.html>
- <https://infini-cloud.net/ja/support_guide_filebrowser_snapshot.html>
- <https://infini-cloud.net/en/support_service_delete.html>
- <https://infini-cloud.net/en/support_account_nonactive.html>
- <https://infini-cloud.net/en/support_guide_webbrowser_sharing_on.html>
