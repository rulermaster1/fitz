# Privacy

Fitz has no server, no account system, no analytics and no telemetry. Everything it stores stays on your phone in the
app's private storage. Data leaves the device only in the cases below, and only to services you configured or a
feature you used needs.

## What leaves the device, and where it goes

| When | Sent to | What |
|---|---|---|
| You ask Fitz something | The AI provider you chose (Anthropic, OpenAI, Google, xAI, Mistral, DeepSeek, Groq, OpenRouter, Together, or your custom endpoint) | Your message, the conversation so far, relevant memories and rules, and — while Fitz works — the text of the screen it is reading and screenshots when it needs to look. Password fields are never read. |
| Voice input with a cloud engine | The speech provider you chose (OpenAI, Groq or Gemini) | The recorded audio and a short list of your vocabulary terms. With the on-device engine, audio stays on the phone (Android's recognizer). |
| Dictation cleanup | Your chosen fast model | The transcript and your vocabulary terms. |
| Web search / page reading | DuckDuckGo (default), or Brave / Tavily if you add a key; the pages Fitz opens | The search query; normal page requests. |
| Stocks and news tools | Yahoo Finance and Google News RSS | Ticker symbols and search terms. |
| Python sandbox (first use) | jsDelivr CDN | A download of the Pyodide runtime. No user data. |
| Update checks | GitHub API (`api.github.com`) | A request for the latest release of this repository. |
| Bug reports | Only if you submit one: GitHub (in your browser) or whatever you share it with | Exactly the report you reviewed. Fitz never submits reports by itself. |
| Applets you allow to fetch | The hosts you approved for that applet | Requests the applet makes. |

Your API keys are encrypted with the Android Keystore and sent only to their own provider. Each provider's own
privacy policy applies to what you send it.

## What stays on the device

Conversations and history, memories and rules, learned app routes, saved Actions, applets, vocabulary, reports and
settings. You can export or wipe all of it in **Hub › System › Data**. Uninstalling Fitz deletes it.

## Accessibility service

Fitz uses Android's accessibility service to read the screen and perform taps only while carrying out a task you
asked for. While idle it listens only for which app is in the foreground. It is not used to collect data in the
background.
