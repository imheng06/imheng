# Screen Coach

Talk with Claude while you play or use your phone. Claude sees your screen during the call, answers you by voice, and can use your phone for you when you ask. A green eye stays on top of your games and apps, so you never have to leave them.

Claude is the only AI in it. It costs nothing extra: it works with your own Claude app and the normal limits of your Claude plan.

[ភាសាខ្មែរ](README.km.md) · [Telegram](#telegram) · [Permissions](#what-android-asks-and-why) · [Costs](#what-it-costs) · [Test report](TESTS.md)

## Install

1. Install the [Claude app](https://play.google.com/store/apps/details?id=com.anthropic.claude) and sign in once.
2. Tap the Screen Coach file on your phone. Allow installing from this source if your phone asks. A warning about an unknown app is normal, because Screen Coach is not in the Play Store. An older Screen Coach is updated and keeps your settings.
3. Open Screen Coach.

In 2027 Google plans to [restrict apps installed from a file](https://developer.android.com/developer-verification) worldwide. Installing or updating Screen Coach will then need a one-time setting on your phone, with a wait of one day. It stays free.

## Set up talking, once

This takes about 2 minutes and connects your own Claude with your phone.

1. In Screen Coach, tap **Copy my link**.
2. Tap **Open Claude** and sign in. Tap **Add**, then **Add custom connector**.
3. Paste the link and tap **Continue**. Choose **No sign-in**, then tap **Add**.
4. Set the tools of Screen Coach to **Always allow**.
5. Go back to Screen Coach.

Paste this link only into Claude. Whoever has it can see your screen while Screen Coach is running.

## Talk

1. Tap **Start** and allow what Android asks. It asks to share your screen every time.
2. Claude opens with a ready message. Tap **Send**. If Claude asks about Screen Coach, choose **Always allow**.
3. Open your game. After a moment Claude greets you. Just answer.
4. Later, whenever you want to say something, tap the green eye and speak.

| The eye | Means |
|---|---|
| Green | Tap it to speak |
| Red | It is listening. Tap it when you have finished, or just stop speaking. |
| Dots | Claude is thinking |
| Loudspeaker | Claude is speaking. Tap it to interrupt. |
| Grey | Paused. Nothing is seen or heard. |

You can say, for example:

- "What should I do now?" or "What did I do wrong?"
- "Open YouTube and search for marketing lessons."
- "Write: I am on my way. Then send it."
- "Goodbye." This ends the call.

For calls, Screen Coach chooses Claude's quickest model, so that you wait less and your limit lasts much longer. For a difficult game, choose a stronger model in Claude before you tap **Send**.

With **Live tips** on, Claude also looks by itself about once a minute and speaks up when it matters. This uses more of your Claude limit.

Without the setup, a tap on the eye opens your Claude app with one picture of the screen and a ready question.

## Let Claude use your phone

Switch on **Let Claude control my phone** in the app and follow the two steps. Then Claude can open apps, search, type, tap and scroll when you ask for it.

- An orange frame shows that Claude is using your phone. **STOP** at the top of the screen ends everything at once.
- The phone asks you before anything is sent, bought, paid or deleted.
- Claude never touches bank and password apps, the settings of the phone, or games. Online games such as Mobile Legends [punish automatic play](https://www.mobilelegends.com/news/articleldetail?newsid=2729660), and you could lose your account.

## Telegram

Claude can find and read your Telegram chats, tell you what is new, summarise long chats and write answers, in Khmer and in English. It uses the official Telegram app on your phone. Screen Coach never signs in to Telegram and never sees your password, code or session.

Set it up once, after [connecting Claude](#set-up-talking-once):

1. In Screen Coach, switch on **Help me with Telegram** and follow the questions. The last one, about notifications, is only for new messages. You can skip it.
2. If you added Screen Coach to Claude before version 3.3: open [Connectors](https://claude.ai/customize/connectors) in Claude, choose Screen Coach and check that **Read the open Telegram chat** is in the list. If not, remove the connector and add it again with **Copy my link**.
3. Write to Claude in its app, or call it with the green eye and speak. You do not need to tap **Start** for writing.

You can say, for example:

- "What is new in my Telegram?"
- "Summarise the group Football since yesterday."
- "សូមអានសាររបស់ Dara ហើយសរសេរចម្លើយឱ្យខ្ញុំ។"

What it does and does not do:

| | |
|---|---|
| **Sending** | The phone shows you the chat and the whole message. Nothing is sent until you tap **Allow**. |
| **Everything serious** | Joining, leaving, blocking, deleting, forwarding, pinning and every button that Screen Coach does not know: the phone asks you each time. |
| **Your codes** | The chat in which Telegram sends codes for signing in is closed to Claude. Codes and passwords in other messages are replaced by "[code hidden]" when the message says that it is a code. |
| **Where your messages go** | Only the chat that Claude opens: from your phone through your own connection to your own Claude, and they stay in that Claude conversation until you delete it. The connection keeps nothing. |
| **When it is connected** | While the screen is on and unlocked. Without a call Claude can use only Telegram, not your other apps. |
| **Stop** | Tap **STOP** at the top of the screen, or switch **Help me with Telegram** off. |

Its limits:

- Telegram opens in front of you while Claude reads, because Claude reads the screen. It cannot work in your pocket or on a locked phone.
- Opening a chat marks its messages as seen. Asking for new messages does not.
- It reads up to 15 screens at once. For very long chats Claude has to go on several times.
- Pictures, voice messages and videos are not understood, only their captions. Secret chats cannot be read: Telegram hides them from other apps.
- The language of Telegram should be English or Khmer.
- Other people did not agree that an AI reads their messages. [Telegram's rules](https://core.telegram.org/api/terms) forbid programs that connect to Telegram to use its data for AI. Screen Coach does not connect to Telegram, it reads your own screen like a screen reader. Whether these rules also mean that is not clear. Use it for your own chats, and not for collecting other people's messages.

## Controls of the eye

Hold the eye to open them. The size and place are remembered.

| | |
|---|---|
| **Drag the eye** | Moves it anywhere on the screen |
| **Smaller**, **Bigger** | Changes its size |
| **Hide** | The eye disappears, and the call goes on. Tap **Show the eye** in the notification or in the app to bring it back. While it is hidden, tap the notification to speak. |
| **Pause** | Nothing is seen, heard or sent until you tap **Resume** |
| **Stop** | Ends the call and screen sharing |

**Pause** and **Stop** are also in the notification and in the app.

## What it costs

Nothing extra.

| Part | Cost |
|---|---|
| Claude | Your normal plan. Each call counts toward its limits. When they are used up, the call ends, and Claude tells you when you can go on. Leave [usage credits](https://support.claude.com/en/articles/12429409-extra-usage-for-paid-claude-plans) off in Claude's settings, so that nothing can be charged beyond your plan. |
| The connection | A small program in your own free Cloudflare account. When the [free amount of a day](https://developers.cloudflare.com/workers/platform/pricing/) is used up, it stops until the next day instead of costing money. |
| The voice | The free speech services of your phone |
| Screen Coach | Free, without advertising |

## What Android asks and why

| Permission | Why | When |
|---|---|---|
| Share the screen | So that Claude can see what you see | At every Start. No app can skip this. |
| Microphone | So that you can speak with Claude. It is used only while the eye is red. | Once |
| Show over other apps | For the green eye and the STOP button | Once |
| Notifications | For Pause, Stop and the hidden eye | Once |
| Run in the background | So that the battery saver does not end your call. You can refuse. | Once |
| Accessibility | So that Claude can tap and type. This permission is powerful: it lets the app read the screen and tap. | Only if you switch on phone control |
| Read notifications | So that Claude can tell you about new Telegram messages. Screen Coach looks only at Telegram, only when Claude asks, and keeps nothing. | Only if you switch on help with Telegram. You can skip it. |
| Internet | For the connection with Claude | Android does not ask |

## Privacy

- During a call, Claude gets a picture of your whole screen each time you speak, and also when it looks by itself. The pictures and words go through your own connection to your own Claude, and nowhere else. The connection passes them on and keeps nothing.
- **Pause** before you open something private. While phone control is on, Screen Coach also recognises bank and password apps and does not show them to Claude.
- Your phone turns your voice into text with its own speech service, on most phones the one by Google. Claude gets the text, not the sound. That service may use the internet.
- While the call is on, the phone keeps small pictures of the last 12 seconds in its memory, so that you can ask "What just happened?". They are never stored in a file.

## If something does not work

| You see | Do this |
|---|---|
| "A step is missing" under **Help me with Telegram** | Turn it off and on again and follow the questions. |
| "Connecting…" under **Help me with Telegram** does not go away | Check the internet. If you pasted no link into Claude yet, do the [setup](#set-up-talking-once). |
| The switch for the eye or for phone control is grey | Tap it once and tap OK. Go back to Screen Coach, tap **App info**, then ⋮ at the top right, then **Allow restricted settings**. Now turn the switch on. |
| Claude does not greet you | Look into the Claude app: did you tap **Send**, and does Claude ask for permission to use Screen Coach? Choose **Always allow**. |
| "Claude did not answer" | Tap the eye to call again. Perhaps your Claude limit is used up; the Claude app tells you until when. |
| Claude does not open by itself | Tap the notification at the top of the screen. On a Vivo phone you can end this for good: phone settings → **Apps** → Screen Coach → **Permissions** → **Background pop-ups** → allow. The names can differ a little on your phone. |
| It does not understand you | Speak close to the phone and turn the game's own voice chat off, because only one app can use the microphone. |
| "The speech service of this phone may not use the microphone" | Phone settings → **Apps** → **Google** → **Permissions** → **Microphone** → allow it. Then tap the eye again. |
| The phone has no voice | Install [Speech Recognition and Synthesis by Google](https://play.google.com/store/apps/details?id=com.google.android.tts). |
| The eye is gone | Open Screen Coach and tap **Start** again. Newer Android versions end screen sharing when the phone locks. |
| A Vivo phone stops the app by itself | Phone settings → **Battery** → **Background power consumption management** → Screen Coach → allow it. The names can differ a little on your phone. |
| The text of other notifications is hidden | Android does this while the screen is shared. Tap **Stop** when you have finished. |
| "The screen is black" | That app blocks pictures of the screen (banking, some video). |
| "App not installed" | Do not delete the old Screen Coach, or you must do the setup again. Restart the phone and try once more. |

## What it cannot do

- **No live video.** An ordinary Claude plan has no live video connection for other apps. Claude gets pictures instead: from the moment you speak and a few seconds before, and about once a minute by itself.
- **One tap on Send for each call.** Anthropic does not let other apps send a message for you.
- **No instant answers.** They take a few seconds, and Claude can be wrong.
- **No endless calls.** A call lasts until your Claude limit is used up.
- **No automatic playing.** Some games and tournaments also forbid helpers that give advice. Check the rules before ranked matches.

## Development

| Command | Does |
|---|---|
| `./gradlew assembleRelease` | builds `app/build/outputs/apk/release/app-release.apk` |
| `./gradlew testReleaseUnitTest lintRelease` | unit tests and lint |
| `./gradlew connectedReleaseAndroidTest` | uses the whole app on a phone or emulator, with stand-ins for Claude and for the speech services |
| `cd relay && npm ci && npm test` | tests the connection in Cloudflare's own runtime |

How it works: Claude cannot be built into another app for free, because Anthropic [allows signing in with a Claude plan only in its own apps](https://code.claude.com/docs/en/legal-and-compliance). So it works the other way round. The phone is a [custom connector](https://support.claude.com/en/articles/11175166-get-started-with-custom-connectors-using-remote-mcp) for the user's own Claude. The folder `relay` holds a small Cloudflare Worker that passes on Claude's requests to the phone. The first phone that connects owns it, and everybody else gets nothing.

Releases are signed with a private key described by `signing.properties`, which is not in this repository. Without that file, builds are signed with a throwaway key and cannot update an installed release. The line `relay=` in the same file builds in the address of the user's own relay, and `model=` the Claude model that a call asks for. The address stays private as well, so the finished app file is given to its user directly and not published here.
