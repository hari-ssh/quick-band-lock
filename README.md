# Quick Band Lock

Lightweight rooted Android app for **Qualcomm Snapdragon** devices that lets you create **RAT Lock + Band Lock presets** and trigger them from **1×1 home screen widgets** with near-zero idle RAM and battery usage.

Powered by the `:modem` engine from **[btsearch/bunnylock](https://github.com/btsearch/bunnylock)** (GPL-3.0).

## Features (v1)
- **First-open band fetch:** Connects via root (`su`), reads the phone's supported `2G / 3G / 4G / 5G` bands from the modem, and saves them locally.
- **Auto SIM detection:** Automatically skips SIM selection if only 1 SIM is inserted; lets you pick `SIM 1` / `SIM 2` on dual-SIM phones.
- **Multi-select RAT lock:** Checkboxes for `2G`, `3G`, `4G`, and `5G` (pick one or any combination).
- **Dynamic supported band list:** Shows only your phone's supported bands matching the checked RATs.
- **1×1 Home Screen Widgets:** Pin directly from the app (`+ Widget` / `Save & Add to Home Screen`) or add manually via your launcher's widget picker. Active preset highlights green; includes a built-in **Unlock All / Auto** safety preset.
- **30-second auto-shutdown:** Root helper stays alive for 30s for instant back-to-back switching, then closes automatically (0 idle RAM & battery).

## Roadmap
- v2: Tower / Cell Lock presets (ARFCN / EARFCN / PCI)

## License
GPL-3.0 — see [LICENSE](LICENSE). Credits to **btsearch/bunnylock** for the `:modem` module.
