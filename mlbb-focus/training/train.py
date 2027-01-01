"""Train the SelectiveFocus segmenter: MobileNetV3-Small encoder (ImageNet) + light decoder, 7 classes, 448x208 input."""
import os, sys, json, glob, time
os.environ['TF_CPP_MIN_LOG_LEVEL'] = '2'
import numpy as np, cv2, tensorflow as tf
from concurrent.futures import ProcessPoolExecutor
sys.path.insert(0, '.')
import overlay
W, H, NC = 448, 208, 7
D = 'gen/data'

def prep(a):
    """Render overlays once, store at 640x288 as jpg-free arrays."""
    b, seed = a
    cv2.setNumThreads(1)
    rgb = cv2.imread(b + '_rgb.png')[..., ::-1]
    m = (cv2.imread(b + '_mask.png', 0) // 50).astype(np.uint8)
    im, l = overlay.draw(rgb, m, json.load(open(b + '.json')), seed)
    im = cv2.resize(im, (720, 324), interpolation=cv2.INTER_AREA)
    l = cv2.resize(l, (720, 324), interpolation=cv2.INTER_NEAREST)
    return im, l

def aug(im, l, r):
    h, w = l.shape
    # crop-zoom keeps objects within the scale range of a phone at 20:9 and of cropped footage
    s = r.uniform(.5, 1.0); ar = r.uniform(.9, 1.12)
    cw, ch = int(w * s), min(h, int(h * s * ar))
    x, y = r.integers(0, w - cw + 1), r.integers(0, h - ch + 1)
    im = cv2.resize(im[y:y+ch, x:x+cw], (W, H), interpolation=cv2.INTER_AREA if s > .62 else cv2.INTER_LINEAR)
    l = cv2.resize(l[y:y+ch, x:x+cw], (W, H), interpolation=cv2.INTER_NEAREST)
    if r.random() < .5: im, l = im[:, ::-1].copy(), l[:, ::-1].copy()
    im = im.astype(np.float32)
    if r.random() < .35:  # soft backgrounds (low graphics setting, already blurred footage)
        k = (l == 0).astype(np.float32); k = cv2.erode(k, np.ones((3, 3)))[..., None]
        im = im * (1 - k) + cv2.GaussianBlur(im, (0, 0), r.uniform(.8, 4)) * k
    if r.random() < .5:
        hsv = cv2.cvtColor(np.clip(im, 0, 255).astype(np.uint8), cv2.COLOR_RGB2HSV).astype(np.int32)
        hsv[..., 0] = (hsv[..., 0] + r.integers(-10, 11)) % 180
        hsv[..., 1] = np.clip(hsv[..., 1] * r.uniform(.5, 1.5), 0, 255)
        im = cv2.cvtColor(hsv.astype(np.uint8), cv2.COLOR_HSV2RGB).astype(np.float32)
    im = (im / 255) ** r.uniform(.65, 1.5) * 255
    im = (im - 128) * r.uniform(.75, 1.25) + 128 + r.uniform(-25, 25)
    if r.random() < .35: im = cv2.GaussianBlur(im, (0, 0), r.uniform(.3, 1.1))
    if r.random() < .5: im = im + r.normal(0, r.uniform(1, 7), im.shape)
    im = np.clip(im, 0, 255).astype(np.uint8)
    if r.random() < .2:  # footage of another shape is letterboxed by the app
        k = int(W * r.uniform(.05, .28)); im[:, :k] = 0; im[:, W-k:] = 0; l[:, :k] = 0; l[:, W-k:] = 0
    if r.random() < .5:
        im = cv2.imdecode(cv2.imencode('.jpg', im, [1, int(r.integers(25, 90))])[1], 1)
    return im, l

def build():
    inp = tf.keras.Input((H, W, 3), name='rgb')
    enc = tf.keras.applications.MobileNetV3Small(input_tensor=inp, alpha=1.0, minimalistic=True, include_top=False, weights='imagenet', include_preprocessing=True)
    # last tensor at each stride
    feats = {}
    for lay in enc.layers:
        o = lay.output
        if len(o.shape) == 4 and o.shape[1]: feats[H // o.shape[1]] = o
    L = tf.keras.layers
    def sep(x, c):
        x = L.DepthwiseConv2D(3, padding='same', use_bias=False)(x); x = L.BatchNormalization()(x); x = L.ReLU()(x)
        x = L.Conv2D(c, 1, use_bias=False)(x); x = L.BatchNormalization()(x); return L.ReLU()(x)
    def lat(x, c): return L.BatchNormalization()(L.Conv2D(c, 1, use_bias=False)(x))
    k = sorted(feats); print({a: feats[a].shape for a in k})
    x = sep(lat(enc.get_layer(index=-1).output if False else feats[k[-1]], 96), 96)
    g = L.GlobalAveragePooling2D(keepdims=True)(x); x = L.Add()([x, L.Conv2D(96, 1)(g)])
    for st, c in ((16, 64), (8, 48), (4, 32), (2, 24)):
        x = L.Conv2D(c, 1)(x); x = L.Resizing(H // st, W // st, interpolation='bilinear')(x)
        x = L.Add()([x, lat(feats[st], c)]); x = sep(x, c)
    x = L.Conv2D(NC, 1, name='logits')(x)   # 224x104
    return tf.keras.Model(inp, x), enc

def loss_fn(y, p):
    """y: [B,h,w] at output stride 2. CE with class weights + foreground dice."""
    cw = tf.constant([1., 3., 3.5, 2.5, 2., 1.5, 2.])
    yo = tf.one_hot(y, NC); lp = tf.nn.log_softmax(p); pr = tf.exp(lp)
    w = tf.gather(cw, y)
    ce = tf.reduce_sum(-tf.reduce_sum(yo * lp, -1) * w) / tf.reduce_sum(w)
    fg = 1 - pr[..., 0]; yf = 1 - yo[..., 0]
    dice = 1 - tf.reduce_mean((2 * tf.reduce_sum(fg * yf, [1, 2]) + 50) / (tf.reduce_sum(fg, [1, 2]) + tf.reduce_sum(yf, [1, 2]) + 50))
    act = tf.reduce_sum(pr[..., 1:5], -1); ya = tf.reduce_sum(yo[..., 1:5], -1)
    d2 = 1 - tf.reduce_mean((2 * tf.reduce_sum(act * ya, [1, 2]) + 50) / (tf.reduce_sum(act, [1, 2]) + tf.reduce_sum(ya, [1, 2]) + 50))
    return ce + .5 * dice + .7 * d2

def iou(cm): return np.diag(cm) / np.maximum(cm.sum(0) + cm.sum(1) - np.diag(cm), 1)

if __name__ == '__main__':
    if not os.path.exists('x.npy'):
        bs = sorted(b[:-9] for b in glob.glob(D + '/*_mask.png'))
        with ProcessPoolExecutor(4) as ex: res = list(ex.map(prep, [(b, i * 17 + 5) for i, b in enumerate(bs)], chunksize=32))
        np.save('x.npy', np.stack([a for a, _ in res])); np.save('y.npy', np.stack([b for _, b in res])); del res
    X, Y = np.load('x.npy', mmap_mode='r'), np.load('y.npy', mmap_mode='r'); n = len(X); nv = 300
    print('images', X.shape, 'class share', np.round(np.bincount(np.array(Y[::20]).ravel(), minlength=7) / Y[::20].size, 4), flush=True)
    MIN = float(os.environ.get('MINUTES', 40)); B = 16
    m, enc = build(); print('params', m.count_params(), flush=True)
    steps = int(os.environ.get('STEPS', 4000))
    lr = tf.keras.optimizers.schedules.CosineDecay(1e-4, steps, warmup_target=2.5e-3, warmup_steps=200, alpha=.02)
    opt = tf.keras.optimizers.AdamW(lr, weight_decay=1e-4, clipnorm=1.)
    def gen():
        r = np.random.default_rng()
        while True:
            i = int(r.integers(0, n - nv)); im, l = aug(np.array(X[i]), np.array(Y[i]), r)
            yield im, l[1::2, 1::2].astype(np.int32)
    sig = (tf.TensorSpec((H, W, 3), tf.uint8), tf.TensorSpec((H // 2, W // 2), tf.int32))
    ds = tf.data.Dataset.range(2).interleave(lambda _: tf.data.Dataset.from_generator(gen, output_signature=sig), cycle_length=2, num_parallel_calls=2).batch(B, drop_remainder=True).prefetch(4)
    @tf.function(jit_compile=False)
    def step(x, y):
        with tf.GradientTape() as t: l = loss_fn(y, m(tf.cast(x, tf.float32), training=True))
        g = t.gradient(l, m.trainable_variables); opt.apply_gradients(zip(g, m.trainable_variables)); return l
    vx = np.stack([cv2.resize(np.array(X[i]), (W, H), interpolation=cv2.INTER_AREA) for i in range(n - nv, n)])
    vy = np.stack([cv2.resize(np.array(Y[i]), (W // 2, H // 2), interpolation=cv2.INTER_NEAREST) for i in range(n - nv, n)])
    def val():
        cm = np.zeros((NC, NC))
        for i in range(0, nv, 20):
            p = m(tf.cast(vx[i:i+20], tf.float32), training=False).numpy().argmax(-1); cm += np.bincount((vy[i:i+20].astype(int) * NC + p).ravel(), minlength=NC * NC).reshape(NC, NC)
        fg = np.array([[cm[0, 0], cm[0, 1:].sum()], [cm[1:, 0].sum(), cm[1:, 1:].sum()]])
        return iou(cm), iou(fg)[1], cm
    t0 = time.time(); ls = []
    for i, (x, y) in enumerate(ds):
        ls.append(float(step(x, y)))
        if i % 100 == 0: print(i, round(np.mean(ls[-100:]), 4), f'{time.time()-t0:.0f}s', flush=True)
        if i and i % 500 == 0 or i == steps:
            a, f, cm = val(); print('VAL', i, np.round(a, 3), 'fg', round(f, 3), flush=True); m.save('seg.keras')
        if i == steps: break
    np.save('val_cm.npy', cm)
