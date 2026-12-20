"""Draws the app icon (packaging/app.ico): a blue rounded tile, red record dot, sound waves."""
from PIL import Image, ImageDraw
S = 1024
img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
d = ImageDraw.Draw(img)
# blue vertical gradient tile
tile = Image.new("RGBA", (S, S))
td = ImageDraw.Draw(tile)
for y in range(S):
    t = y / S
    td.line([(0, y), (S, y)], fill=(int(59 + (29 - 59) * t), int(130 + (78 - 130) * t), int(246 + (216 - 246) * t), 255))
mask = Image.new("L", (S, S), 0)
ImageDraw.Draw(mask).rounded_rectangle([40, 40, S - 40, S - 40], radius=220, fill=255)
img.paste(tile, (0, 0), mask)
# sound waves (white arcs) right of the dot
cx, cy = 400, S // 2
for i, r in enumerate((250, 360, 470)):
    d.arc([cx - r, cy - r, cx + r, cy + r], start=-42, end=42, fill=(255, 255, 255, 235 - i * 45), width=58)
# red record dot with white ring
d.ellipse([cx - 175, cy - 175, cx + 175, cy + 175], fill=(255, 255, 255, 255))
d.ellipse([cx - 140, cy - 140, cx + 140, cy + 140], fill=(220, 38, 38, 255))
d.ellipse([cx - 85, cy - 110, cx - 5, cy - 50], fill=(255, 255, 255, 90))
img.save("app.ico", sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)])
img.resize((256, 256), Image.LANCZOS).save("app.png")
print("ok")
