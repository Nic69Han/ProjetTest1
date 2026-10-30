---
title: Qwen-Image 2.1 Uncensored Demo
emoji: 🖼️
colorFrom: gray
colorTo: purple
sdk: gradio
sdk_version: 5.49.1
app_file: app.py
python_version: "3.12"
pinned: false
short_description: ComfyUI-backed demo of Qwen-Image-2.1 (uncensored GGUF)
models:
  - abenzerps/Qwen-Image-2.1-Uncensored-Quantized
---

# Qwen-Image 2.1 Uncensored — demo Space (Gradio SDK)

Gradio front-end driving a headless **ComfyUI** (with the `leejet/ComfyUI-GGUF` fork), both installed
at first boot by `bootstrap.py`. Model: `abenzerps/Qwen-Image-2.1-Uncensored-Quantized` (Q4_K_M).

- Needs a **paid GPU Space** (L4 / A10G or better). ZeroGPU does not work: ComfyUI runs as a subprocess.
- The model has **no built-in safety checker**; only a baseline prompt filter and an 18+ checkbox are added.
  Keep the Space private. Model license: Qwen Research License.
- First boot installs ComfyUI and downloads ~15 GB; restarts repeat it unless persistent storage is attached.
