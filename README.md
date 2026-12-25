# Quick Answer

An Android app that studies your topic and notes, listens to the interviewer, and shows a short spoken-style answer.

## Set up (about 10 minutes, one time)

**On the Windows PC**

1. Install Ollama from https://ollama.com/download.
2. Open a command window and run `ollama pull gemma4:e2b`. If you already use it for the debate app, skip this.
3. Open Ollama, go to Settings, and turn on **Expose Ollama to the network**.
4. If Windows asks about the firewall, allow **private networks** only. Never forward port 11434 on your router, because Ollama has no password.

**On the phone** (Android 8 or newer)

1. Copy `quick-answer.apk` to the phone and tap it. Android asks to allow installing from this source. Allow it.
2. Connect the phone to the same Wi-Fi as the PC.
3. In the app, open Settings and press **Find my PC**. If it finds nothing, run `ipconfig` on the PC, type its IPv4 address, and press **Connect**.
4. Press **Test the speed**.

## Use

1. **New topic**: write the topic, add documents (PDF, Word, PowerPoint, HTML, text) or paste notes, and press **Save and study**. This takes some minutes. Do it before the interview.
2. Read the prepared answers once. Tap any answer to correct it. Answers in your own words are the best ones.
3. Press **Start interview** and allow the microphone. Put the phone near you. It keeps listening until you press End.
4. If they cut in while you are reading an answer, the app drops your own words, takes only the question, and gives a justification.

Tell the interviewer if you use this in a real interview. Many companies do not allow live help. It works very well for practice.

## Which voice to choose

| | Phone's own | Offline Indian English |
|---|---|---|
| Technology words (Postgres, FastAPI) | Better | Weaker, the app repairs common ones |
| Between sentences | Restarts, a very short gap | Never stops |
| Internet | May need it | Not needed after a small download |

## Speed

| Question | What you see | When |
|---|---|---|
| Matches a prepared answer | The full answer | At once |
| Anything else | The AI's words, or a true line from your notes if the AI is slow. The AI then adds to it | In about 0.7 seconds after the question ends |

The full AI answer depends on the PC. With a graphics card it is quick. Without one it can take 5 to 15 seconds, so the prepared answers matter more. More detail in the notes gives better prepared answers.

## If something does not work

| Problem | Try |
|---|---|
| Cannot reach Ollama | Same Wi-Fi? Is "Expose Ollama to the network" on? Some office and college Wi-Fi blocks phones from reaching PCs. Use a phone hotspot for both. |
| It does not hear | Check the microphone permission. A phone call or another recording app takes the microphone away. |
| Wrong words heard | Move the phone closer to the interviewer, or type the question at the bottom. |

## Build it yourself

Open this folder in Android Studio and press Run. Tests: `./gradlew test`. To install a build of your own over the given APK, uninstall that one first, because the signing key is different.

See `docs/PLAN.md` for the design.
