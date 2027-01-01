# Turns the renders into the pictures in the app. Renders (Blender as a Python module, about 2 minutes each):
#   python3 plain.py 40 150 cockw.png     the capsule with two empty wells and six keys
#   python3 dial.py 40 150 cock.png  the same with the ticks of the speed dial and the volume knob
#   plain.py with four and with eight keys (change the line "keys=") gives cock4.png and cock8.png
# Then: python3 pack.py <folder with the renders> <drawable-nodpi>
import sys
from PIL import Image, ImageDraw, ImageFilter
src, out = sys.argv[1], sys.argv[2]
def small(n): return Image.open(f'{src}/{n}.png').convert('RGB').resize((1280, 720), Image.LANCZOS)
def save(im, n): im.save(f'{out}/{n}.webp', quality=94, method=6, exact=True); print(n, im.size)
def disc(im, x, y, r, half):
    big = Image.new('L', (half * 8, half * 8)); ImageDraw.Draw(big).ellipse(((half - r) * 4, (half - r) * 4, (half + r) * 4, (half + r) * 4), fill=255)
    cut = im.crop((x - half, y - half, x + half, y + half)).convert('RGBA'); cut.putalpha(big.resize((half * 2, half * 2), Image.LANCZOS)); return cut
save(small('cockw'), 'cockpit')
for n in (4, 8): save(small(f'cock{n}').crop((0, 552, 1280, 720)), f'cockpit_keys{n}')
both = small('cock')
save(disc(both, 262, 292, 172, 180), 'cockpit_dial')
save(disc(both, 1036, 292, 157, 160), 'cockpit_knob')
