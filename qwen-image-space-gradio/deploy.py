"""Publish this folder as a Gradio-SDK Hugging Face Space.

Prerequisite: `pip install huggingface_hub` then `hf auth login` (or set HF_TOKEN).
Usage:  python deploy.py [space-name] [--hardware l4x1] [--public]
"""
import argparse
from huggingface_hub import HfApi

p = argparse.ArgumentParser()
p.add_argument("name", nargs="?", default="qwen-image-2-1-uncensored-demo")
p.add_argument("--hardware", default="l4x1", help="GPU flavor, e.g. l4x1, a10g-small, a10g-large")
p.add_argument("--public", action="store_true", help="make the Space public (default: private)")
a = p.parse_args()

api = HfApi()
repo_id = f"{api.whoami()['name']}/{a.name}"
api.create_repo(repo_id, repo_type="space", space_sdk="gradio",
                space_hardware=a.hardware, private=not a.public, exist_ok=True)
api.upload_folder(folder_path=".", repo_id=repo_id, repo_type="space",
                  ignore_patterns=["deploy.py", "__pycache__/*", "*.pyc", "ComfyUI/*", "model_cache/*"])
print(f"Done: https://huggingface.co/spaces/{repo_id}  (GPU hardware bills per hour while running)")
