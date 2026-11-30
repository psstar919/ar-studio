# AR Studio: your own WebAR platform

AR that opens in any phone browser. No app, no login, no subscription. Everything runs free on GitHub Pages using open-source libraries (three.js, MindAR, model-viewer, MediaPipe).

## Pages

| Page | What it does |
|---|---|
| `index.html` | **Dashboard**: your projects, templates, new project, import |
| `editor.html` | **No-code editor**: add 3D models, images, videos, text and buttons; move, rotate and scale them; animations; tap links; target picture and tracking file; preview and publish |
| `view.html` | **Viewer**: what people see when they scan the QR code |
| `tryon.html` | **Jewellery try-on**: ring on finger, earrings and necklace on face, photo and share |
| `quick.html` | **Quick links**: one model, or several jewellery pieces each with its own animation |
| `assets/` | Published scene files, models, logos |

## AR types
- **Image tracking**: content appears on a picture (packaging, card, poster, jewellery photo). Works on almost any phone.
- **Floor / table**: place at real size in the room. Android uses WebXR or Scene Viewer; iPhone uses Quick Look.
- **Face**: hats, crowns, glasses and jewellery that follow the face (front camera).

## Editor features
Built-in shapes (ring, gem, crown, heart, cube, sphere) · upload .glb models (their animations play automatically) · images · videos · text · buttons with links (Buy now, Call, Website) · pop-in, hover and spin animations · undo/redo · duplicate · keyboard shortcuts (W/E/R, Delete, Ctrl+Z, Ctrl+D) · brand name and colour · autosave in the browser.

## Go live (once)
1. Create a **public** GitHub repo, e.g. `ar-studio`.
2. Upload everything in this folder, keeping the `lib` and `assets` folders.
3. Go to **Settings → Pages**, choose Branch `main` and `/ (root)`, then Save.
4. Open `https://<your-username>.github.io/ar-studio/`

## Publish an experience
1. In the editor, click **Publish**, then **Download scene file**.
2. Upload that file to the `assets` folder of the repo and commit.
3. Share the link or QR code shown in the Publish window. The models, pictures and tracking data are all inside that one file.

**Preview** works straight away on the same browser, before publishing.

## Notes
- Projects are saved in the browser you made them in. Use **Publish → Download scene file** as a backup, and **Import scene file** on the dashboard to edit it on another computer.
- Keep each scene under about 15 MB (compress .glb models with Draco and keep videos short) so it opens fast on phones.
- Analytics: `view.html` sends events to `track()`. Put a free PostHog or Supabase URL in `ANALYTICS_URL` to collect views, devices and clicks.
