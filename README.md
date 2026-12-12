<p align="center">
  <img src="docs/icon.svg" width="96" alt="Hi-Res Audio icon">
</p>

<h1 align="center">Hi-Res Audio</h1>

<p align="center">
  Keeps your Bluetooth headphones at their best sound quality.<br>
  One Quick Settings tile. Nothing else to think about.
</p>

<p align="center"><a href="README.de.md">Deutsch</a></p>


## What it does

- **Picks the best codec** your headphones can do, like LDAC, aptX HD, AAC or Samsung Seamless, in the highest quality.
- **Keeps it that way.** Many phones fall back to lower quality after reconnecting. Hi-Res Audio sets it again.
- **Remembers every pair of headphones** with its own settings.
- **Stays out of your way:** no app icon, no ads, no internet access. Just a tile in Quick Settings.

Tile on: your chosen quality is kept. Tile off: Android decides as usual.

## What you need

- Android 13 or newer
- [Shizuku](https://shizuku.rikka.app/) — a free helper app. Normal apps aren't allowed to change Bluetooth codecs; Shizuku makes it possible without root.

## Setup

1. Install [Shizuku](https://shizuku.rikka.app/) and start it (the app explains how).
2. Download **HiResAudio.apk** from [Releases](../../releases/latest) and install it.
3. Open Quick Settings, tap the pencil to edit, and add the **Hi-Res Audio** tile.
4. Tap the tile and allow access when Shizuku asks.

Done. From now on your headphones play in the best quality they support.

## Choosing settings yourself

Long-press the tile to open the settings. Tap a device, then choose the codec, sample rate, bit depth and, for LDAC, the bitrate. Each device keeps its own choice.

## Good to know

- **Music stutters with LDAC?** 990 kbps needs a very clean connection. Choose 660 kbps or *Adaptive* instead.
- **After restarting your phone**, start Shizuku again and pull down Quick Settings once. The tile then picks up where it left off.
- **Samsung Dual Audio** (two headphones at once) always uses the basic SBC codec. That's a Samsung limit. If SBC stays on afterwards, turn Bluetooth off and on.
- **LE Audio** connections (LC3) can't be changed by this app.
- **Samsung Seamless** (SSC) only works with Galaxy Buds on Galaxy phones.

Tested on a Samsung Galaxy phone with Sony and Samsung headphones. Other phones should work but haven't been tested.

## Build it yourself

Releases are built and signed automatically by [GitHub Actions](.github/workflows/build.yml).

To build it on your own computer, run [`build.ps1`](build.ps1) in PowerShell. The script lists the tools it needs at the top: a JDK, Android build-tools, the Android platform and the [Shizuku API](https://github.com/RikkaApps/Shizuku-API) libraries.

## License

[MIT](LICENSE). Uses the [Shizuku API](https://github.com/RikkaApps/Shizuku-API) (Apache License 2.0).
