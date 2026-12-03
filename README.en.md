<p align="center">
  <img src="docs/logo.png" width="96" height="96" alt="Doorstep Guestbook Icon" />
</p>

<h1 align="center">Doorstep Guestbook</h1>

<p align="center">
  <b>Zero-dependency, vanilla-authentic doorstep guestbooks for Minecraft 1.20.1 Forge</b><br/>
  3 Furniture Forms · 6 Vanilla Woods · Pixel Parchment Journal · Live Quill & Seal Feedback
</p>

<p align="center">
  <a href="README.md">简体中文</a> ·
  <span>Minecraft Forge 1.20.1</span> ·
  <span>Apache-2.0</span>
</p>

---

## Overview

In multiplayer worlds and cozy survival servers, friends often drop by to admire your build while you are away. **Doorstep Guestbook** gives every cottage, inn, and library a warm vanilla-style place to leave a quick greeting and a pixel stamp.

Place a guestbook on your porch table, by your entrance on a pedestal, or mounted flush on the wall beside your door. Visitors right-click to open a parchment journal, sign a short message, and press one of 6 preset pixel stamps. Homeowners can customize the cover title and welcome note, pin favorite memories, or stamp a crimson **Thanked** seal onto visitor notes.

## Screenshots

<p align="center">
  <img src="docs/images/variants.png" width="760" alt="All 18 wood and form variants" />
</p>

<table align="center">
  <tr>
    <td align="center">
      <img src="docs/images/ui-cover.png" width="370" alt="Oak cover spread and note composer" /><br/>
      <sub>Cover welcome page, parchment composer &amp; 6 stamps (Oak Crimson)</sub>
    </td>
    <td align="center">
      <img src="docs/images/ui-notes.png" width="370" alt="Visitor notes spread with stamps" /><br/>
      <sub>Visitor notes spread with pressed ink stamps (Cherry Rose)</sub>
    </td>
  </tr>
</table>

## Features

- **3 Furniture Forms × 6 Vanilla Woods = 18 Distinct Blocks**
  - **Tabletop Guestbook**: Gold-cornered oak tray, flat-open hardcover ledger, glass inkwell, quill, and stone stamp.
  - **Guestbook Pedestal**: Stepped plinth with gold corner caps, collared pillar, 22.5° reading lectern, and a level side writing tray.
  - **Wall Guestbook**: Beveled wall plaque with brass studs, stepped wooden brackets, tilted book rack, and compact side tray.
  - **6 Tailored Hardcover Palettes**: Oak (Crimson / Emerald Jade), Spruce (Pine Green / Amber), Birch (Indigo / Lapis), Dark Oak (Manor Plum / Amethyst), Cherry (Sakura Rose / White Jade), and Bamboo (Teal / Celadon). Wood textures directly reference vanilla blocks for seamless resource-pack support.
- **Vanilla Pixel-Art Parchment UI**
  - Cover trims match the placed wood variant, with smooth open and page-corner flip micro-animations.
  - Crisp 2D player heads, timestamps, and 6 preset pixel stamps (Footprint, Heart, Home, Star, Compass, Lantern).
  - In-place host tools to edit the book title and welcome message, pause or reopen new entries, pin notes, press a crimson Thank-You seal, or delete entries.
- **Subtle In-World Micro-Animations**
  - When a visitor signs, the 1:1 pixel quill lifts smoothly out of the inkwell, writes across the open page with ink and sparkle particles, and glides back to rest.
  - Unread visitor notes emit a gentle warm sparkle hint when the host walks nearby.
- **Grief Protection & NBT Preservation**
  - Optional owner/OP-only break protection prevents accidental or malicious removal.
  - Breaking a guestbook preserves every entry, welcome message, stamp, and thank-you seal inside item NBT so moving house never loses your memories.
  - Pure notes and preset stamps with **zero external mod dependencies**.

## Crafting

All 3 forms craft from standard vanilla materials (using any of the 6 supported wood sets):

- **Tabletop Guestbook**: `Gold Nugget + Book and Quill + Gold Nugget` over `3 × Wood Slabs`
- **Guestbook Pedestal**: `Gold Nugget + Book and Quill + Gold Nugget` over `Stripped Log / Bamboo Block` over `3 × Wood Slabs`
- **Wall Guestbook**: `3 × Planks` / `Gold Nugget + Book and Quill + Gold Nugget` / `Wood Slab`

## Server Configuration

Generated per world at `serverconfig/doorstepguestbook-server.toml`:

| Key | Default | Description |
| --- | --- | --- |
| `maxEntries` | `64` | Maximum entries stored per guestbook (oldest unpinned entry evicted when full) |
| `maxMessageLength` | `140` | Maximum length per visitor note |
| `maxWelcomeLength` | `160` | Maximum length for the host welcome message |
| `submitCooldownSeconds` | `30` | Cooldown in seconds between signing the same book |
| `ownerOnlyBreak` | `true` | Restrict breaking placed guestbooks to the host or operators (`level >= 2`) |
| `allowVisitorDeleteOwn` | `true` | Allow visitors to delete their own entries |
| `enableWorldParticles` | `true` | Enable in-world writing and unread hint particles |

## Requirements & Building

- **Runtime**: Minecraft `1.20.1` + Forge `47.3.33+` (required on both client and server, zero dependencies)
- **Build**: JDK 17+ (Gradle 8.8 verified with JDK 21)

```bash
./gradlew check build
```

Output JAR: `build/libs/doorstep-guestbook-forge-1.20.1-<version>.jar`.

## License

Licensed under the [Apache-2.0](LICENSE) license.
