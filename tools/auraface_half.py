# Stores float weights of an ONNX model at half precision, with a Cast back to float before use.
# Usage: python auraface_half.py in.onnx out.onnx
import onnx,sys,numpy as np
from onnx import numpy_helper,helper,TensorProto
m=onnx.load(sys.argv[1]); g=m.graph
new_inits=[];casts=[]
for t in list(g.initializer):
    a=numpy_helper.to_array(t)
    if a.dtype==np.float32 and a.size>=1024:
        h=numpy_helper.from_array(a.astype(np.float16),t.name+"__h")
        new_inits.append(h)
        casts.append(helper.make_node("Cast",[t.name+"__h"],[t.name],to=TensorProto.FLOAT,name=t.name+"__cast"))
    else: new_inits.append(t)
del g.initializer[:]; g.initializer.extend(new_inits)
nodes=casts+list(g.node); del g.node[:]; g.node.extend(nodes)
# drop stale value_info for inputs listed in graph.input with same names
keep=[i for i in g.input if i.name=="data"]; del g.input[:]; g.input.extend(keep)
onnx.checker.check_model(m)
onnx.save(m,sys.argv[2]); print("saved",len(casts),"casts")
