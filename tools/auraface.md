# Face model

MemoryStack makes face prints with **AuraFace v1** by fal (https://huggingface.co/fal/AuraFace-v1),
licensed Apache-2.0 and trained on commercially usable data. Only its recognition model
(`glintr100.onnx`) is used; the other files in that repository come from InsightFace and are not
licensed for commercial use, so they are not used.

The model is too big for git (260 MB). To build the app:

```sh
curl -L -o glintr100.onnx https://huggingface.co/fal/AuraFace-v1/resolve/main/glintr100.onnx
# sha256 a7933ea5330113b01c9b60351d8f4c33003f145d8470ac5f0e52ee2effe25c60
pip install onnx
python tools/auraface_half.py glintr100.onnx app/src/main/assets/auraface.onnx
```

`auraface_half.py` stores the weights at half precision (130 MB) with a Cast back to full precision
in front of each, so the phone computes exactly as with the original (cosine 0.9999996 between the
two on test input). The licence is shipped in `app/src/main/assets/licenses/AuraFace-LICENSE.md`.
