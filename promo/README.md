# 宣传片

约 62 秒、1080p / 30fps 的产品宣传片，全部由代码生成，可以随时修改文案后重新渲染。

| 文件 | 作用 |
|---|---|
| `index.html` | 画面：用 canvas 按时间绘制每一帧（流光背景、电视样机、文案、标注），素材是 `docs/screenshots/` 里的真实界面截图 |
| `render.js` | 用 Playwright（Chromium）逐帧渲染，交给 ffmpeg 编码 |
| `music.py` | 配乐：纯程序合成的氛围音乐（和弦铺底 + 段落铃音 + 混响），不含任何采样，没有版权问题 |

## 生成

```bash
# 1.（可选）重新生成界面截图
./gradlew testDebugUnitTest -Pscreenshots
cp launcher/build/screenshots/*.png quiz/build/screenshots/*.png manager/build/screenshots/*.png docs/screenshots/  # 按需

# 2. 画面（约 5–10 分钟）和配乐
node promo/render.js
python3 promo/music.py

# 3. 合成（配乐响度统一到 -16 LUFS）
ffmpeg -i promo/out/video.mp4 -i promo/out/music.wav -af "loudnorm=I=-16:TP=-1.5:LRA=7" \
  -c:v copy -c:a aac -b:a 192k -shortest -movflags +faststart promo/out/简桌面宣传片.mp4
```

只想看某几个时间点的画面：`node promo/render.js --preview 3,17,40`，图片在 `promo/out/`。

## 分镜

| 时间 | 段落 | 文案 |
|---|---|---|
| 0–6s | 开场 | 简桌面 · 纯净 · 简洁 · 会呼吸 |
| 6–13s | 01 沉浸式桌面 | 纯净，没有广告和推荐位 |
| 13–20s | 02 流光色彩 | 焦点移到哪，色彩就流到哪 |
| 20–27s | 03 光影与毛玻璃 | 边缘光 · 毛玻璃 · 柔和投影 · 聚光 |
| 27–33s | 04 主题 | 6 套主题，随心切换 |
| 33–42s | 05 定时答题解锁 | 答对 3 道，才能继续看 |
| 42–47s | 06 双模式 | 一个桌面，两种模式 |
| 47–54s | 07 电视管家 | 卸载、隐藏预装应用、当贝市场安装 |
| 54–62s | 结尾 | 让孩子的屏幕时间，更有分寸 |
