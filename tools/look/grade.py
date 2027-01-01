# Last touch on the rendered pictures: a bluer day and a night in which the car can be seen.
# Run once, straight after pack.py. Usage: python3 grade.py <drawable-nodpi folder>
import sys, numpy as np
from PIL import Image
D = sys.argv[1] + '/'

def load(n):
    a = np.asarray(Image.open(D + n + '.webp').convert('RGBA')).astype(np.float32) / 255
    return a[..., :3].copy(), a[..., 3:].copy()

def save(n, rgb, al):
    a = (np.concatenate([rgb.clip(0, 1), al], 2) * 255 + 0.5).astype(np.uint8)
    solid = a[..., 3].min() == 255
    Image.fromarray(a[..., :3] if solid else a).save(D + n + '.webp', quality=90, method=6, exact=False)

def vivid(c, s):
    g = (c * [0.3, 0.59, 0.11]).sum(2, keepdims=True)
    return g + (c - g) * s

def curve(c, k):  # a little more contrast around the middle
    return c + k * (c - 0.5) * 4 * c * (1 - c)

# Day: the sky gets its blue back, strongest at the top, and the land its colour.
c, a = load('road_day')
h = c.shape[0]; y = np.linspace(0, 1, h)[:, None, None]
sky = np.clip((0.46 - y) / 0.46, 0, 1) ** 0.8
c = vivid(c, 1.35)
c = c * (1 - sky * [0.50, 0.24, 0.04])
save('road_day', curve(c, 0.10), a)
for n in ('tree_broad_day', 'tree_round_day', 'tree_shrub_day'):
    c, a = load(n); save(n, vivid(c, 1.3), a)
for n in ('yaris_day',):
    c, a = load(n); save(n, curve(vivid(c, 1.22), 0.12), a)
# Night: as if the road lamps reach the car and the road.
for n in ('yaris_night',):
    c, a = load(n); save(n, vivid(c ** 0.66 * 1.55, 1.10), a)
c, a = load('road_night')
h = c.shape[0]; y = np.linspace(0, 1, h)[:, None, None]
sky = np.clip((0.44 - y) / 0.10, 0, 1)  # a deep blue sky instead of a brown one
c = c ** 0.88 * 1.14
c = c * (1 - sky) + c * sky * [0.42, 0.72, 0.98]
save('road_night', c, a)
for n in ('road_dusk', 'yaris_dusk'):  # as they are, only saved small
    c, a = load(n); save(n, c, a)
