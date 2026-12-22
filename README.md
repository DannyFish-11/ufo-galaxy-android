# asteroid-hunt

在公开的望远镜存档图像里搜寻移动目标（小行星或海王星外天体），把无法与已知天体对应的**候选体**整理成可供人工复核的证据包。

- 本分支是独立的空白分支，与仓库里的应用代码没有共同历史，**不要合并到主分支**。
- 任务要求全文见 [CLAUDE.md](CLAUDE.md)，进度见 [reports/progress.md](reports/progress.md)。
- 本项目不向 MPC、IAU 或任何机构提交数据。
- 仓库是公开的：候选体坐标未经所有者同意不得推送。
- 图像放在 `data/`，不进 Git。

## 数据来源（计划）

DECam（NOIRLab）为首选，ZTF（IRSA）和 Pan-STARRS1（MAST）为备选；定标检验用 Gaia；已知天体核对用 SkyBoT、JPL、MPC。

## 环境

`pip install -r requirements.txt`
