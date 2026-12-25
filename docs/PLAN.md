# Plan and design

## Requirements and where they are met

| You asked for | How it works | Code |
|---|---|---|
| Topic and documents, deep analysis first | Reads the files, pulls out facts, makes a brief, thinks of likely questions and writes the answers | `Documents`, `Reader`, `Analyzer` |
| Answer within a second | Prepared answer, else the model's words, else a line from the notes at 0.7 s | `Matcher`, `Session` |
| Simple, human, Indian way of talking | Prompt with examples, then a code check for openers and bookish words | `Prompts`, `Voice` |
| Voice in, text out, always on | Foreground service with the microphone, two voice engines | `LiveService`, `Ears` |
| Interruption and justification | Finds the question inside your own speech, stops the old answer, asks the model to justify | `Detector`, `Session` |
| Ollama | Talks to Ollama on the PC over Wi-Fi | `Ollama` |
| Android app | Native Kotlin, Android 8 and newer | `app/` |

## Parts

```
interviewer -> microphone -> voice engine -> repair of tech words -> Detector
                                                                       |
         screen <- Session <- prepared answer (Matcher, on the phone)  <+
                           <- notes search (NotesIndex, on the phone)  <+
                           <- Ollama on the PC, streamed               <+
```

- `core/` has no Android code, so the thinking part is tested quickly on a computer.
- `app/` has the screens, services, storage and voice engines.

## Choices

- **Three sources of an answer.** The model alone cannot promise one second on a PC without a graphics card. The debate app had the same idea: own code speaks first and the AI adds to it.
- **Short notes go to the model whole.** A summary loses detail. Only notes over 3,800 characters are summarised, and then matching parts are added to each question.
- **Invented facts are removed.** A sentence with a known technology name or a figure that is not in the notes or the question is never shown. This catches the most harmful mistakes, not every mistake.
- **The model is kept loaded** for 60 minutes, with one fixed context size, and the brief is read before the first question.
- **Early start.** If the words stay the same for 0.45 seconds and form a question, answering starts before the voice engine confirms the pause.
- **One microphone.** The app tells you apart from the interviewer by comparing speech with the answer on the screen. If you speak in very different words and it sounds like a question, it may answer you.

## Security and privacy

- Notes stay in the app's private storage and are left out of phone backups. The access key is encrypted with the Android Keystore.
- No audio is saved. The transcript is dropped when you leave the last page, unless you share it or keep an answer.
- The phone's own voice engine may send sound to Google or the phone maker. The offline engine does not.
- Ollama on home Wi-Fi uses plain http. Use it on Wi-Fi you trust.

## Next steps worth doing

1. Try it on your phone with a friend asking questions, and note the words it hears wrongly.
2. Separate the two voices by sound, not only by words.
3. A release signing key and a Play Store listing, if you want to share the app.
