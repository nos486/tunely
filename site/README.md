# The website

One page, in plain HTML, CSS and JavaScript. There is nothing to build: `public/` is the website.

- **Try it:** `npx http-server public`, or any other server of static files.
- **Cloudflare Pages:** connect the repository with no build command and `site/public` as the output directory.
- **Cloudflare Workers:** `npx wrangler deploy` in this folder, or connect the repository with `site` as its root directory and `npx wrangler deploy` as the deploy command.

**After any change in `public/`, run `python3 stamp.py`** and commit `index.html` with it. It gives the files new addresses. Otherwise returning visitors get the new page with the old CSS, JavaScript and clips from their cache, and it looks broken.

| File | What it is |
| --- | --- |
| `index.html` | The words and the download links. The links lead to the `debug` release, which always has the newest version, so a release changes nothing here. |
| `style.css` | The look, with the colours of the app and of the intro video |
| `main.js` | The first section, the only one that moves. `SCENES` lists what is on the phone, for how long, and what is drawn around it. Its order is that of the headings in `index.html`. A finger or the mouse turns the phone to the previous or the next one. |
| `phone.js` | The phone in 3D: one WebGL canvas, with the clip of the scene on its glass. Without WebGL the page shows a flat phone from `style.css`. |
| `media/` | Short clips of the app with the first frame of each, two pictures from `docs/screens`, and the fonts |

Keep the phone one canvas, with its glow in the background of the section. As several CSS layers in 3D with a large shadow, the glow flickered in Firefox.

Fonts: Red Hat Display and JetBrains Mono (OFL 1.1). Icons: [Lucide](https://lucide.dev) (ISC). Logos of the systems and GitHub: [Simple Icons](https://simpleicons.org) (CC0).
