"""First-boot setup for the Gradio-SDK Space: install ComfyUI + ComfyUI-GGUF, fetch models, start ComfyUI."""
import os
import subprocess
import sys

ROOT = os.path.dirname(os.path.abspath(__file__))
COMFY = os.environ.get("COMFY_DIR", os.path.join(ROOT, "ComfyUI"))
os.environ["COMFY_DIR"] = COMFY
os.environ.setdefault("COMFY_OUTPUT_DIR", os.path.join(COMFY, "output"))
os.environ.setdefault("MODEL_CACHE", os.path.join(ROOT, "model_cache"))


def _run(*cmd, **kw):
    subprocess.run(cmd, check=True, **kw)


def _clone(url, dest):
    if not os.path.isdir(dest):
        _run("git", "clone", "--depth", "1", url, dest)
        req = os.path.join(dest, "requirements.txt")
        if os.path.isfile(req):
            _run(sys.executable, "-m", "pip", "install", "--no-cache-dir", "-r", req)


def start():
    _clone("https://github.com/comfyanonymous/ComfyUI.git", COMFY)
    _clone("https://github.com/leejet/ComfyUI-GGUF.git", os.path.join(COMFY, "custom_nodes", "ComfyUI-GGUF"))
    _run(sys.executable, os.path.join(ROOT, "download_models.py"))
    log = open(os.path.join(ROOT, "comfyui.log"), "ab")
    subprocess.Popen([sys.executable, "main.py", "--listen", "127.0.0.1", "--port", "8188",
                      "--disable-auto-launch", *os.environ.get("COMFY_ARGS", "").split()],
                     cwd=COMFY, stdout=log, stderr=subprocess.STDOUT)
