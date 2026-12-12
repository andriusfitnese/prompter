# Vendored libraries

Copied from npm so the web app needs no build step and works offline.

| File | Package | Version | License |
| --- | --- | --- | --- |
| `mediabunny.min.mjs` | [mediabunny](https://github.com/Vanilagy/mediabunny) (MP4 reading and writing) | 1.66.7 | MPL-2.0 (`mediabunny.LICENSE`) |
| `vosk.js` | [vosk-browser](https://github.com/ccoreilly/vosk-browser) (offline speech recognition, WebAssembly) | 0.0.8 | Apache-2.0 |

To update: `npm install mediabunny vosk-browser` in a scratch folder, then copy
`node_modules/mediabunny/dist/bundles/mediabunny.min.mjs` and `node_modules/vosk-browser/dist/vosk.js` here.

The English speech model (`models/vosk-model-small-en-us-0.15.tar.gz`) isn't in git:
the deploy workflow downloads it from alphacephei.com and repacks it as a tar.gz.
