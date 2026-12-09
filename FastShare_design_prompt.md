# Task: redesign the FastShare Android app to match its explainer video

You are a senior Android product designer and engineer. Restyle the existing FastShare app (Android client, FastAPI backend) so it looks and feels exactly like the design system below. This is a **visual and motion redesign only**.

## 0. Before writing code
1. Read the repository. Find out whether the UI uses Jetpack Compose or XML Views, and keep that choice.
2. List every existing screen and UI state, and show me a short plan before editing.
3. Do not change networking, auth, tokens/Keystore, grants, correlation, upload, SHA-256 checks, the backend, or the gesture recognition logic. Do not invent features, screens, numbers or claims.
4. Keep all existing tests passing. Run them and the build after each stage and report real results.

## 1. Mood
Dark cinematic stage, warm energetic orange light, very high contrast, generous spacing, large elegant type. Everything feels physical and fast. Dark theme is the primary theme.

## 2. Color tokens
| Token | Value | Use |
|---|---|---|
| bg | #07070A | window background |
| screen | #0C0B10 | gallery background |
| surface | #141118 | cards |
| surfaceTop → surfaceBottom | #201C25 → #0E0C12 | raised card gradient |
| accent | #FF6B35 | primary action, selection, active state |
| accentPressed | #FF8A5C | pressed primary |
| onAccent | #170903 | text and icons on accent |
| accentSoft | #FFC2A6 | secondary warm text |
| ink | #F7F4F2 | primary text |
| dim | #B9B3B0 | secondary text |
| success | #3DDC97 | received, verified |
| danger | #FF4D5E | rejected, failed |
| outline | white at 16% | card borders |

Put these in one theme file. No hard-coded colors in screens. Turn off Material dynamic color so the wallpaper cannot override the palette.

## 3. Typography
- Display and UI: **Space Grotesk** (500, 600, 700).
- Technical values, state labels, hashes: **JetBrains Mono** (500, 600, 700).
- Bundle both as font resources (both are SIL OFL; include the license). Check that O‘zbek characters such as o‘ and g‘ render correctly.
- Scale: display 40sp/700 (letter spacing −0.02em), title 28sp/700, section 20sp/600, body 16sp/500, label 14sp/600. Respect the user's font scale.

## 4. Logo (use exactly this)
```svg
<svg xmlns="http://www.w3.org/2000/svg" viewBox="-80 -80 160 160">
  <rect x="-80" y="-80" width="160" height="160" rx="46" fill="#FF6B35"/>
  <g fill="none" stroke="#180A04" stroke-linecap="round" stroke-linejoin="round">
    <path stroke-width="15" d="M-34 34L34-34M-8-37H37V8"/>
    <path stroke-width="9" d="M-48-2L-24-26M2 48L26 24"/>
  </g>
</svg>
```
Convert it to: an adaptive launcher icon (orange background layer, dark arrow foreground inside the safe zone), a monochrome themed icon, a splash screen icon on `bg`, a white notification icon, and an in-app mark with a soft orange glow.

## 5. Components
- **Cards:** radius 20–24dp, surface gradient, 1dp outline, a short accent bar (36×3dp) on the top-left edge of feature cards. Active card: 2dp accent border and orange glow.
- **Primary button:** full pill, 56dp high, accent fill, onAccent bold text. Press: scale to 0.94 and spring back.
- **Fallback button "Gestsiz yuborish":** always clearly visible in the gallery once a photo is selected; same pill style; slides up from the bottom.
- **Chips:** pill, near-black fill (#141216 at 92%), 1dp outline, 600 weight.
- **Gallery grid:** 3 columns, 6dp gap, tile radius 10dp. Selected tile: 3dp accent border and a round accent check badge. A grabbed tile dims to 22%.
- **Receive screen:** radial warm-dark gradient (#241A22 → #09090D), three expanding orange rings with "Ready"; on arrival the photo scales into the centre, a short orange flash, then "Received" in success green. Show it only after verification succeeds.
- **State strip:** mono labels `idle → hand detected → grabbed → carrying → released`; the current one has an accent fill and glow. Bind it to the real state machine.
- **Errors/rejection:** danger border, a short horizontal shake (about 250ms), plain-language text saying what happened and what to do.

## 6. Hand Transfer Mode (signature screen)
- Camera preview in a rounded 24dp frame with four accent corner brackets.
- Draw the 21 MediaPipe landmarks on the real preview: bones as 2dp warm-white lines over a wider translucent orange line; joints as white dots with an accent ring and soft glow; fingertips slightly larger. Handle front-camera mirroring and the preview crop so points sit on the real hand.
- On first detection, light the landmarks up one by one in about 600ms.
- **Grab:** the photo card springs from its tile to the palm position, with a warm-white 3dp frame, orange glow, a short motion trail and an expanding ring. Light haptic. Play a punchy "whoop".
- **Carry:** the card follows the palm with a spring (stiffness about 330, damping ratio 0.62), stretching slightly along its velocity and tilting with horizontal speed.
- **Release:** the card flies off with the hand's momentum; different "whoop"; stronger haptic.
- **Receiver:** soft landing: a 13% squash that decays without bouncing, a tiny 2–3dp screen shake, soft thud, confirmation tick.
- The animation is only feedback. It must never show success before the backend and SHA-256 check confirm it. The sender's screen cannot move a card physically onto the other phone: the receiver plays its own arrival animation when the real event comes in.
- Create your own short sound files or use properly licensed ones. Respect silent mode and provide a setting to turn sounds off.

## 7. Motion
Snappy spring easing: tiny anticipation, fast rise, small overshoot, one settle. Typical 250–450ms. No elastic bouncing, no slow fades. Honour the system "remove animations" setting: skip shake, trails and overshoot.

## 8. Quality bar
- Contrast at least 4.5:1 for text; touch targets at least 48dp; content descriptions for TalkBack.
- Smooth on a mid-range phone: no per-frame allocations in the overlay, avoid heavy live blur, stop the camera and animations when not visible.
- Layouts work on small and large screens and respect system insets and the camera cutout.
- Do not add performance numbers, user counts or "validated on devices" claims anywhere.

## 9. Order of work
1. Theme, fonts, logo and icons.
2. Shared components.
3. Gallery and receive screens.
4. Hand Transfer Mode overlay and motion.
5. Sounds, haptics, accessibility.

After each stage: build, run tests, show screenshots, and say plainly what you could not verify without a real device.
