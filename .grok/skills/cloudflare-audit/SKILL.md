---
name: cloudflare-audit
description: >
  Scoped security review of this Android overlay using the Cloudflare
  security-audit skill in guidance mode. Use when reviewing the manifest,
  MediaProjection, the overlay window, or SharedPreferences. Do not start a
  six-phase audit.
---

# Cloudflare audit (scoped)

The method lives in `C:\Users\EDUARD\.grok\skills\security-audit\SKILL.md`. Use guidance mode on the diff you were given. Do not start a six-phase audit, do not spawn a hunter swarm, and do not write an audit output tree.

This app has no Cloudflare Worker and no server. The person who installed it is the only user. Still check the boundaries the briefs name:

- MediaProjection starts only from the user's tap on Старт. The token is not logged.
- The foreground notification has no remaining counts and no controls.
- SharedPreferences store RoiBox fractions only.
- The manifest has no permission the overlay brief does not name.
- Nothing hooks the game process or hides the overlay from the system.

A finding needs a concrete path and a concrete result. Write the report. Do not edit the app. Do not probe a live device, a URL, or another user's screen.
