"""Download the model files from the Hub and link them into ComfyUI's model folders."""
import os
from huggingface_hub import hf_hub_download

REPO = os.environ.get("MODEL_REPO", "abenzerps/Qwen-Image-2.1-Uncensored-Quantized")
# Pin a commit hash here for reproducible, tamper-resistant builds.
REVISION = os.environ.get("MODEL_REVISION", "main")
COMFY = os.environ.get("COMFY_DIR", "/home/user/ComfyUI")
CACHE = os.environ.get("MODEL_CACHE", "/home/user/model_cache")

FILES = [
    # (path in the repo, ComfyUI models sub-folder)
    (os.environ.get("UNET_REPO_PATH", "qwen-image-2.1-UC-Q4_K_M.gguf"), "diffusion_models"),
    (os.environ.get("TEXT_ENCODER_REPO_PATH", "text_encoders/qwen3vl_8b_int8_convrot.safetensors"), "text_encoders"),
    (os.environ.get("VAE_REPO_PATH", "vae/qwen_image_2.1_vae_bf16.safetensors"), "vae"),
]

for repo_path, folder in FILES:
    src = hf_hub_download(REPO, repo_path, revision=REVISION, local_dir=CACHE)
    dest_dir = os.path.join(COMFY, "models", folder)
    os.makedirs(dest_dir, exist_ok=True)
    dest = os.path.join(dest_dir, os.path.basename(repo_path))
    if os.path.lexists(dest):
        os.remove(dest)
    os.symlink(os.path.abspath(src), dest)
    print(f"ready: {dest}")
