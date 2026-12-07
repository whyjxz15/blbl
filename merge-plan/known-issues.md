# 潜在待解决问题

记录已发现但暂缓处理的疑似 bug / 需装机验证的问题。处理完的挪到 CHANGELOG。

## 播视频 IjkPlayer 闪退（出现过一次后消失）

- 现象：v0.1.29-merge.26 播视频时选 IjkPlayer 内核直接闪退；v0.1.29-merge.19 同场景正常；之后复测又不闪退了，且与直播的「提高直播码率」开关无关（用户实测排除）。
- 已查：merge.18→merge.26 的 115 文件 diff 里 IjkPlayerEngine.kt 一行未动（引擎目录只改了 ExoPlayerEngine 和接口），闪退源头不在 IJK 封装代码。
- 嫌疑排序：①IJK × HLS(fMP4)——直播取流协议可反转 HLS，IJK 走 ffmpeg 原生 demuxer，老版 so 对 fMP4 HLS 支持差，native 崩溃=闪退（但用户说播视频闪退，与直播无关，此嫌疑对不上）；②直播弹幕列表/表情图新 UI（与引擎无关，嫌疑低）；③渲染视图（直播）单独设置（1e02c72，.26 含，IJK 渲染路径新建 TextureView/SurfaceView）。
- 复现信息缺失：无崩溃日志（用户当时没导日志）。下次再遇到：立刻到「关于应用 → 导出日志」或「关于应用 → 局域网导出日志」扫码导出，native 崩溃日志里有 SIGSEGV / libijkplayer.so 字样。
- 状态：暂搁置，等复现+日志。
