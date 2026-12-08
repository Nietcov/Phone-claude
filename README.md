# Phone Claude

An Android app that lets Claude look through your phone's files over the Claude API.

## What it can do
- List folders and search for files by name across your storage
- Read text files (txt, csv, json, md, code…)
- Look at photos and screenshots and describe them
- Create text files and folders, and move or rename files. Each of these asks you to tap **Allow** first.
- There is no delete tool.

## Get the APK
1. Every push to this repo builds the app on GitHub (Actions tab, about 3–5 minutes).
2. Open the repo's **Releases** page on your phone and tap **PhoneClaude.apk**.
3. Open the downloaded file. Allow "Install unknown apps" when asked.
   If Play Protect warns about an unknown developer, tap **More details → Install anyway**.

## First run
1. Turn on **All files access** when the app asks.
2. Paste your Anthropic API key in **Settings**. The default model is `claude-sonnet-5-5`, and you can change it there.

## Notes
- Your API key is stored in the app's private storage on your phone and sent only to `api.anthropic.com`.
- Photos and files you ask about are sent to the Claude API to be read.
- API use is billed to your Anthropic Console account. Tap **New chat** to start fresh and keep costs down.
- Each build is signed with a new debug key, so you may need to uninstall the old version before installing a new one.
