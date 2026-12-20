# Silero VAD

[English](README.md) | 简体中文

- 版本：snakers4/silero-vad v6.2.3
- 来源：https://github.com/snakers4/silero-vad/blob/v6.2.3/src/silero_vad/data/silero_vad.onnx
- 上游 SHA-256：1a153a22f4509e292a94e67d6f9b85e8deb25b4988682b7e174c65279d8788e3
- 内置模型 SHA-256：7a45d7846d186e76a17a2ed32ff4c8326d49b7b66255604eded8f7c0bb308e23
- 内置模型大小：1,311,632 字节（上游：2,327,524 字节）
- 许可证：../licenses/SileroVAD-LICENSE（MIT）

内置模型只保留上游的 16 kHz 分支：8 kHz 网络与顶层采样率选择器已移除，16 kHz 权重和算子保持不变。输入（`input`、`state`、`sr`）与输出（`output`、`stateN`）保留原始顺序，以兼容 sherpa-onnx。`sr` 仍作为未使用的接口输入保留；该模型仅支持 16 kHz 音频。

每次计算接收 64 个上下文样本，再接 512 个新样本。Kotlin 负责上下文缓冲与端点判定；sherpa-onnx 负责循环模型状态，并在每次录音会话开始时重置。

如需从上游模型重新生成，在仓库根目录运行：

```sh
uv run scripts/prune_silero_vad.py /path/to/upstream/silero_vad.onnx app/src/main/assets/vad/silero-v6.2.3.onnx
```

脚本会校验上面的上游 SHA-256，并在保存前验证生成的 ONNX 图。它不会量化或重新导出网络。
