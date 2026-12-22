# 进度

## 第 0 步 环境检查（2026-12-22）：受阻

**网络**：以下 7 个域名全部被运行环境的网络策略拒绝（代理返回 CONNECT 403，不是站点自身故障）。

| 域名 | 用途 | 结果 |
|---|---|---|
| astroarchive.noirlab.edu | DECam 图像 | 被拦截 |
| irsa.ipac.caltech.edu | ZTF 图像 | 被拦截 |
| mast.stsci.edu | Pan-STARRS1 图像 | 被拦截 |
| ssd-api.jpl.nasa.gov | JPL 已知天体核对 | 被拦截 |
| www.minorplanetcenter.net | MPC 核对 | 被拦截 |
| ssp.imcce.fr | SkyBoT 核对 | 被拦截 |
| gea.esac.esa.int | Gaia 星表 | 被拦截 |

**硬盘**：可用 60 GB，因此 `data/` 上限为 30 GB。

**软件**：requirements.txt 中的 8 个 Python 包已安装，导入正常。Find_Orb 已从 conda-forge 安装（findorb 0.0.20251104，附 DE430t 历表），`fo` 可以启动，尚未用真实观测试算。

**尚未开始**：第 1 至 6 步。没有下载任何图像，没有候选体，没有使用模拟数据。
