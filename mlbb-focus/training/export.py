import os;os.environ['TF_CPP_MIN_LOG_LEVEL']='2'
import numpy as np,tensorflow as tf,cv2,time,train
m=tf.keras.models.load_model('seg.keras',compile=False);f=tf.function(lambda x:m(x,training=False)).get_concrete_function(tf.TensorSpec((1,208,448,3),tf.float32))
X,Y=np.load('x.npy',mmap_mode='r'),np.load('y.npy',mmap_mode='r');r=np.random.default_rng(1)
def rep():
    for i in r.integers(0,len(X)-300,200):yield[train.aug(np.array(X[i]),np.array(Y[i]),r)[0][None].astype(np.float32)]
c=tf.lite.TFLiteConverter.from_concrete_functions([f],m);c.optimizations=[tf.lite.Optimize.DEFAULT];c.representative_dataset=rep
c.target_spec.supported_ops=[tf.lite.OpsSet.TFLITE_BUILTINS_INT8];c.inference_input_type=tf.uint8;c.inference_output_type=tf.int8
b=c.convert();open('seg.tflite','wb').write(b);print('size',len(b))
t=tf.lite.Interpreter(model_content=b,num_threads=2);t.allocate_tensors();I,O=t.get_input_details()[0],t.get_output_details()[0];print('in',I['quantization'],'out',O['quantization'])
def logits(x):
    x=x.astype(np.float32);s,z=I['quantization'];t.set_tensor(I['index'],np.clip(np.round(x/s+z),0,255).astype(np.uint8)[None]);t.invoke();return (t.get_tensor(O['index'])[0].astype(np.float32)-O['quantization'][1])*O['quantization'][0]
def run(x):
    q=logits(x);e=np.exp(q-q.max(-1,keepdims=True));e/=e.sum(-1,keepdims=True);return 1-e[...,0],q.argmax(-1).astype(np.uint8)
if __name__=='__main__':
    cm=np.zeros((7,7));n=len(X);t0=time.time()
    for i in range(n-300,n):
        p=run(cv2.resize(np.array(X[i]),(448,208),interpolation=cv2.INTER_AREA))[1];y=cv2.resize(np.array(Y[i]),(224,104),interpolation=cv2.INTER_NEAREST);cm+=np.bincount((y.astype(int)*7+p).ravel(),minlength=49).reshape(7,7)
    print('int8 IoU bg hero minion monster turret ui effect',np.round(train.iou(cm),3));fg=cm[1:,1:].sum();print('foreground IoU',fg/(cm.sum()-cm[0,0]),'recall',fg/cm[1:].sum(),'precision',fg/cm[:,1:].sum(),'ms',(time.time()-t0)/300*1000)
