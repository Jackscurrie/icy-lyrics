# Icy Lyrics Desktop 1.4.0

## What's changed

- Spotify browsing and song selection do less background work. Repeated lookups share in-flight requests, and older results cannot replace the current song.
- Lyric Creator search reuses recent results and ignores superseded searches.
- Fullscreen opens with less layout work. Scrolling and rapid view changes reuse the visible lyric rows and clean up listeners on exit.
- Hover over the album cover for playback and volume controls. Move the mouse to show the toolbar above the art. It fades after a second of inactivity. The large heart overlay is gone.
- Removed popout lyrics and kept the mini-player slot clear.
- Check **Settings → About & legal** to see the running version.

## Install or update

[Install Icy Lyrics](https://jackscurrie.com/icy-lyrics) or download the JavaScript file below. Existing desktop installations check for verified updates when Spotify starts. Normal updates preserve your local TTML files and Lyric Creator drafts.

Use a Spotify version supported by your [Spicetify release](https://github.com/spicetify/cli/releases). This release updates the desktop extension only. The lyrics API compatibility version remains 6.3.12.
