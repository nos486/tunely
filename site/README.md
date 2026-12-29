# The website

One page, in plain HTML, CSS and JavaScript. There is nothing to build: `public/` is the website.

- **Try it:** `npx http-server public`, or any other server of static files.
- **Cloudflare Workers:** `npx wrangler deploy` in this folder, or connect the repository with `site` as its root directory and `npx wrangler deploy` as the deploy command.
- **Cloudflare Pages:** connect the repository with no build command and `site/public` as the output directory.

| File | What it is |
| --- | --- |
| `index.html` | The words and the download links. The links lead to the `debug` release, which always has the newest version, so a release changes nothing here. |
| `style.css` | The look, with the colours of the app and of the intro video |
| `main.js` | The scenes that move with the scroll. `SCENES` lists the clips on the phone, and what appears around it at which second. |
| `media/` | Clips of the app, screenshots made smaller from `docs/screens`, the intro video, and the fonts |

When a protocol is added to Tunely, add it to the list in `index.html`, and to the number above it.

Fonts: Red Hat Display and JetBrains Mono (OFL 1.1). Icons: [Lucide](https://lucide.dev) (ISC).
