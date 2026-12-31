# Test report

Version 3.3, 31 December 2026. The automatic tests run on **simulated phones with Android 16**. A real phone has held real calls too, but not everything is known about them. This page says honestly what is tested and what is not.

## Verified

These tests run automatically after every change ([results](https://github.com/imheng06/imheng/actions)). They use the finished app on Android 16 the way a person does. Stand-ins take the place of Claude and of the phone's speech services.

| What | Result |
|---|---|
| Install, permissions, Start, screen sharing, turning the phone, Stop | Passed |
| The eye: move, resize, hide, bring back from the notification, and it is never in the picture | Passed |
| A call: greeting, listening, answering, interrupting, live tips, goodbye | Passed |
| Pause: nothing is seen, heard or sent, even if Claude asks | Passed |
| Claude does not come back, or the connection breaks: the app says so, and the next tap starts a new call | Passed |
| Phone control: open an app, type, scroll, tap | Passed |
| Safety: the phone asks before sending, STOP ends everything at once, and passwords are not read | Passed |
| Telegram without a call: find a chat, read long and Khmer messages in order, tell what is new | Passed with a stand-in for Telegram |
| Telegram safety: the phone shows the whole message and the name before sending, a refusal sends nothing, leaving a group asks first, sign-in codes stay hidden, STOP ends the connection | Passed with a stand-in for Telegram |
| Bank and password apps, the phone's settings and games are refused | Passed as a test of these rules, without the real apps |
| Claude gets an answer within its limit of 60 seconds, and words from the last moment are not lost | Passed |
| Speed and battery: 20 seconds of waiting take 10 ms of computing time, 20 seconds of a call about 340 ms | Measured |
| Memory: 36 MB before 50 pictures and 37 MB after them | Measured |
| The connection: Claude reaches only the phone of its owner, strangers get nothing, it recovers after a break, and it still knows its phone after it has slept | Passed, in Cloudflare's own runtime |
| The app says why it could not hear the user, and what helps | Passed |
| Update from version 2.1 to 3.0 without deleting it | Passed, by hand |
| The connection in the user's Cloudflare account answers from outside with a valid certificate, and refuses a wrong key | Passed, by hand |

## Partially tested

| What | What was tested | What is missing |
|---|---|---|
| Real calls: the user's own phone with the user's own Claude, version 3.0 | Three calls, the longest about 16 minutes. The numbers of the connection show that Claude spoke, got a picture about once a minute and used the phone. They also showed a fault: Claude lost contact after long silences. Fixed in 3.1. | Whether the phone understood the user's voice, which the numbers cannot show |
| The real Claude with the app on a simulated phone | It greeted, read the drawn game correctly, answered a spoken question and did not mind sounds of the game | Opening an app and sending a message. Both passed with a stand-in for Claude. |
| Long silences with the real Claude | It stayed on the line for 55 silent seconds, and was back within one second after a phone that did not answer | The same on a real phone |
| Claude's quick model for calls | It gave the right advice on four drawn game screens, about 1 to 5 seconds after each question. A short call used about 15 times less of the plan's limit than with the next stronger model. | Real games, which show much more at once |

## Untested

- **The real Telegram app.** The tests use a stand-in that is built like it. The real one may name its buttons differently.
- **Telegram help on a real phone,** also whether a Vivo keeps the connection alive in the background.
- **Battery and warmth** of a real phone over hours, and how the battery saver of a Vivo treats the app.
- **The phone's own speech service,** in English and in Khmer, above all in a loud game. The automatic tests use a stand-in for it.
- **Real games** such as Mobile Legends.

## Blocked

These wishes are not possible for free, or not allowed. The app does the closest thing that is.

| Wish | Why not | Instead |
|---|---|---|
| Live video | A Claude plan has no live video connection for other apps. Only the paid interface could come close to it. | Pictures: from the moment the user speaks, from the seconds before, and about once a minute with Live tips |
| No tap on Send | Anthropic does not let other apps send a message for the user | One tap for each call |
| Unlimited calls | Every plan has a limit | A quick model that uses little of it |
| Claude plays online games | Games such as Mobile Legends punish automatic play | Spoken advice |
| Seeing bank apps and some videos | These apps block pictures of the screen, and Android obeys | A message that the screen is black |
