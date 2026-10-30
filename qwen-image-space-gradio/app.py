"""Gradio front-end for a headless ComfyUI running Qwen-Image 2.1 (uncensored GGUF)."""
import io
import os
import random
import re
import time
import uuid

import gradio as gr
import requests
from PIL import Image

import bootstrap

bootstrap.start()  # install ComfyUI, fetch models, launch it (sets COMFY_* env vars)

COMFY_URL = os.environ.get("COMFY_URL", "http://127.0.0.1:8188")
COMFY_OUTPUT_DIR = os.environ.get("COMFY_OUTPUT_DIR", os.path.join(os.environ["COMFY_DIR"], "output"))
UNET_FILE = os.environ.get("UNET_FILE", "qwen-image-2.1-UC-Q4_K_M.gguf")
CLIP_FILE = os.environ.get("TEXT_ENCODER_FILE", "qwen3vl_8b_int8_convrot.safetensors")
VAE_FILE = os.environ.get("VAE_FILE", "qwen_image_2.1_vae_bf16.safetensors")
GENERATION_TIMEOUT = int(os.environ.get("GENERATION_TIMEOUT", "300"))
MAX_SEED = 2**31 - 1

RESOLUTIONS = {
    "1024 x 1024 (square)": (1024, 1024),
    "1152 x 896 (landscape)": (1152, 896),
    "896 x 1152 (portrait)": (896, 1152),
    "1344 x 768 (wide)": (1344, 768),
    "768 x 1344 (tall)": (768, 1344),
}

# ---- baseline guardrail (NOT a complete moderation system) -------------------------------
_MINOR = re.compile(
    r"\b(child|children|kid|kids|minor|minors|underage|toddler|infant|baby|preteen|pre-teen|"
    r"teen|teens|teenage|teenager|loli|lolita|shota|schoolgirl|schoolboy|school girl|school boy|"
    r"young girl|young boy|little girl|little boy)\b", re.I)
_SEXUAL = re.compile(
    r"\b(nude|naked|nsfw|sex|sexual|sexy|porn|porno|pornographic|erotic|explicit|topless|"
    r"undressed|lingerie|fetish|genitals|nipples|orgasm|hentai|bondage)\b", re.I)
_AGE = re.compile(r"\b(\d{1,2})\s*[- ]?\s*(?:yo|y/o|yrs?|years?)[- ]?(?:old)?\b", re.I)


def check_prompt(text: str):
    """Return a refusal reason, or None if the prompt passes the baseline filter."""
    if not _SEXUAL.search(text):
        return None
    if _MINOR.search(text) or any(int(m.group(1)) < 18 for m in _AGE.finditer(text)):
        return "Sexual content involving minors is never allowed."
    return None


# ---- ComfyUI client ----------------------------------------------------------------------
def build_workflow(prompt, negative, width, height, steps, cfg, seed):
    """API-format graph mirroring the official Comfy-Org 'Qwen Image 2.1 text-to-image' template
    (euler / simple, 25 steps, cfg 1), with the GGUF loader swapped in for UNETLoader."""
    return {
        "1": {"class_type": "UnetLoaderGGUF", "inputs": {"unet_name": UNET_FILE}},
        "2": {"class_type": "QwenImage21Cache",
              "inputs": {"model": ["1", 0], "device": "auto", "dtype": "default"}},
        "3": {"class_type": "CLIPLoader",
              "inputs": {"clip_name": CLIP_FILE, "type": "qwen_image", "device": "default"}},
        "4": {"class_type": "VAELoader", "inputs": {"vae_name": VAE_FILE}},
        "5": {"class_type": "TextEncodeQwenImage21",
              "inputs": {"clip": ["3", 0], "prompt": prompt, "negative_prompt": negative}},
        "6": {"class_type": "EmptyLatentImage",
              "inputs": {"width": width, "height": height, "batch_size": 1}},
        "7": {"class_type": "KSampler",
              "inputs": {"model": ["2", 0], "positive": ["5", 0], "negative": ["5", 1],
                         "latent_image": ["6", 0], "seed": seed, "steps": steps, "cfg": cfg,
                         "sampler_name": "euler", "scheduler": "simple", "denoise": 1.0}},
        "8": {"class_type": "VAEDecode", "inputs": {"samples": ["7", 0], "vae": ["4", 0]}},
        "9": {"class_type": "SaveImage",
              "inputs": {"images": ["8", 0], "filename_prefix": "space"}},
    }


def comfy_ready() -> bool:
    try:
        return requests.get(f"{COMFY_URL}/system_stats", timeout=3).ok
    except requests.RequestException:
        return False


def run_workflow(workflow) -> Image.Image:
    r = requests.post(f"{COMFY_URL}/prompt",
                      json={"prompt": workflow, "client_id": str(uuid.uuid4())}, timeout=30)
    if r.status_code != 200:
        raise gr.Error(f"ComfyUI rejected the workflow: {r.text[:500]}")
    pid = r.json()["prompt_id"]

    deadline = time.time() + GENERATION_TIMEOUT
    while time.time() < deadline:
        hist = requests.get(f"{COMFY_URL}/history/{pid}", timeout=10).json()
        entry = hist.get(pid)
        if entry:
            if entry.get("status", {}).get("status_str") == "error":
                raise gr.Error("Generation failed inside ComfyUI (see comfyui.log).")
            images = entry.get("outputs", {}).get("9", {}).get("images", [])
            if images:
                info = images[0]
                img = requests.get(f"{COMFY_URL}/view", timeout=30, params={
                    "filename": info["filename"], "subfolder": info.get("subfolder", ""),
                    "type": info.get("type", "output")})
                img.raise_for_status()
                image = Image.open(io.BytesIO(img.content)).convert("RGB")
                try:  # do not keep user images on disk
                    os.remove(os.path.join(COMFY_OUTPUT_DIR, info.get("subfolder", ""), info["filename"]))
                except OSError:
                    pass
                return image
        time.sleep(1)
    raise gr.Error(f"Timed out after {GENERATION_TIMEOUT}s.")


def generate(prompt, negative, resolution, steps, cfg, seed, randomize, adult_ok):
    if not adult_ok:
        raise gr.Error("Please confirm you are 18+ and accept the usage rules.")
    prompt = (prompt or "").strip()
    if not prompt:
        raise gr.Error("Write a prompt first.")
    reason = check_prompt(prompt)
    if reason:
        raise gr.Error(reason)
    if not comfy_ready():
        raise gr.Error("The model server is still starting (first boot downloads ~15 GB). Retry in a minute.")
    seed = random.randint(0, MAX_SEED) if randomize else int(seed)
    width, height = RESOLUTIONS[resolution]
    wf = build_workflow(prompt, negative or "", width, height, int(steps), float(cfg), seed)
    return run_workflow(wf), seed


# ---- UI ----------------------------------------------------------------------------------
with gr.Blocks(title="Qwen-Image 2.1 Uncensored Demo") as demo:
    gr.Markdown(
        "# Qwen-Image 2.1 — uncensored GGUF demo\n"
        "Runs `abenzerps/Qwen-Image-2.1-Uncensored-Quantized` (Q4_K_M) through ComfyUI. "
        "The model has **no built-in content filter**; this demo only adds a baseline prompt check. "
        "Never generate sexual content involving minors or intimate imagery of real people. "
        "Prompts and images are not stored. Model license: Qwen Research License.")
    with gr.Row():
        with gr.Column():
            prompt = gr.Textbox(label="Prompt", lines=5,
                                placeholder="A rain-soaked neon street at night, cinematic photo, 35mm…")
            negative = gr.Textbox(label="Negative prompt (optional)", lines=2)
            resolution = gr.Dropdown(list(RESOLUTIONS), value="1024 x 1024 (square)", label="Resolution")
            with gr.Row():
                steps = gr.Slider(10, 50, value=25, step=1, label="Steps")
                cfg = gr.Slider(1.0, 6.0, value=1.0, step=0.1, label="CFG (official default: 1.0)")
            with gr.Row():
                seed = gr.Number(value=0, precision=0, label="Seed")
                randomize = gr.Checkbox(value=True, label="Random seed")
            adult_ok = gr.Checkbox(label="I am 18 or older and accept the usage rules above.")
            go = gr.Button("Generate", variant="primary")
        with gr.Column():
            out = gr.Image(label="Result", type="pil")
            used_seed = gr.Number(label="Seed used", interactive=False, precision=0)
    go.click(generate, [prompt, negative, resolution, steps, cfg, seed, randomize, adult_ok],
             [out, used_seed], concurrency_limit=1, api_name="generate")

demo.queue(max_size=8)

if __name__ == "__main__":
    demo.launch(server_name="0.0.0.0", server_port=int(os.environ.get("PORT", 7860)), show_api=False)
