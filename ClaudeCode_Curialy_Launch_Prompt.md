# TASK FOR CLAUDE CODE: LAUNCH THE FASTSHARE PRODUCTION RUN ON curialy.tech AND REPORT WITH A SCREENSHOT

You are running on the user's own computer (Linux, user `muhamad`, screen is ON and unlocked). The user is in Uzbekistan; **talk to the user in Uzbek**, keep messages short. You control the desktop through computer use (screenshot, click, type, scroll) if that tool is available in your session. Your job is to start another AI agent on the web service **curialy.tech**, hand it the FastShare project, confirm it is really working, and send the user a screenshot link.

## GOAL
Open Brave, use the user's existing curialy.tech session, give the AI there access to this computer through the user's VPS, tell it the project path `/home/muhamad/DEV/FastShare`, make it start executing `/home/muhamad/DEV/FastShare/FastShare_FINAL_PRODUCTION_PROMPT.md`, take a screenshot of it working, upload the screenshot to MrDrive, and give the user the link.

## HARD RULES
1. **Never type, guess, read aloud, or store any password, token, API key, 2FA code, or SSH private key.** If a login, CAPTCHA, 2FA or permission dialog needs the user, stop at that exact screen, tell the user in Uzbek what to do (one sentence), and wait. Brave is normally already signed in; check first.
2. Do not click anything that deletes data, buys/subscribes, changes billing, or shares/publishes things publicly, unless the user told you to.
3. Do not edit, delete, or commit anything inside `/home/muhamad/DEV/FastShare` yourself. You only launch the other agent. Never touch `ROADMAP.MD`. Never touch ports 5432-5434.
4. Before every click: take a screenshot, find the element, click its exact center; after every click, take another screenshot to confirm. After 3 failed attempts on the same step, stop and report what you see.
5. Screenshots you upload must not show passwords, tokens, API keys, or private data.
6. Evidence over claims: only say "the agent is working" if a screenshot shows it producing real output after the prompt was sent. If it shows an error, login page, or idle chat, say exactly that.
7. If you have no computer-use / screenshot tool in this session, say so plainly in Uzbek and stop; do not pretend.

## STEPS
1. Screenshot the whole screen. Confirm `/home/muhamad/DEV/FastShare/FastShare_FINAL_PRODUCTION_PROMPT.md` exists.
2. Launch Brave (`brave-browser &` or `brave &`, or from the app menu). New tab, open `https://curialy.tech`. If a login is required, stop and ask the user to log in; do not enter credentials.
3. In the curialy UI find where an AI agent can be connected to a machine/server/VPS/MCP/SSH. Route: curialy AI -> the user's VPS -> this computer. Use an existing saved VPS entry. If host/username/port/key is needed and not saved, stop and ask the user; never invent details or paste private keys. Verify by asking the AI: "Run `whoami && hostname && pwd` on my computer and show the output." Expected whoami = muhamad. If different, report exactly and stop.
4. Send this message to the curialy AI in one go:

```
Hozirgi ish: FastShare loyihasini 100% production-ready holatga keltirish.

Loyiha mening kompyuterimda (VPS orqali ulangansan):
PATH: /home/muhamad/DEV/FastShare
GitHub: qos1mov/FastShare

Birinchi qadam: shu faylni TO'LIQ o'qi va undagi barcha ko'rsatmalarga qat'iy amal qil:
/home/muhamad/DEV/FastShare/FastShare_FINAL_PRODUCTION_PROMPT.md

Muhim qoidalar (faylda ham bor):
- Dalilsiz "tayyor" dema; har bir natijani haqiqiy buyruq chiqishi bilan ko'rsat.
- ROADMAP.MD ga tegma, o'chirma, commit qilma. Product/ va FastShare_design_prompt.md ni ham mendan so'ramay commit qilma.
- 5432-5434 portlarga tegma. Lokal test: PostgreSQL 55440, Redis 56390.
- Keystore ~/.fastshare/release ni qayta yaratma, hech qayerga commit qilma.
- Xavfli git buyruqlari (force push, reset --hard, clean -fd) mumkin emas.
- Men bilan o'zbek tilida, qisqa gaplash.

Stage A dan hoziroq boshla (git status, to'liq baseline testlar). Tasdiq so'rama, ishni boshla va har bosqich oxirida 3-6 qatorda natijani yoz.
```

5. Wait 30-90 seconds, screenshot. Look for real activity (reads the prompt file, runs git status, tests). Approve only clearly mission-related commands inside the project folder; anything destructive or outside it, do not approve and tell the user. Wait up to 5 minutes for first meaningful output.
6. Take a clear screenshot of Brave showing the chat with the agent's work. Save as `/tmp/fastshare_agent_working.png`. Check it is not blank and has no secrets. Upload with the MCPHUB MrDrive tool (`mrdrive push`, folder `FastShare`, create with `create_folder` if needed), then get the share link (`get` / `refresh_link`). If MrDrive tools are unavailable, say so and leave the file in /tmp.
7. Report to the user in Uzbek, max ~6 lines: (1) Brave/curialy: ochildi / login kerak; (2) whoami natijasi; (3) agent holati: ishlayapti / xato / kutmoqda, ekrandan aniq nima ko'rindi; (4) skrinshot linki; (5) agar to'xtagan bo'lsa, qaysi qadamda va nima kerak.

Do not claim success on anything you did not see on screen.
