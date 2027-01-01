# What Apple Notes does, and how Jarvis Note does it

Research for version 1.0, when the app was called MyNotes. The left side comes from Apple's iPhone guide for iOS 27, read in December 2026 (links in
each part). Jarvis Note is a separate app with its own design. It copies no Apple name, symbol, font or picture.

**Status words:** *Built* = works in Jarvis Note. *Partly* = something named in the row is missing. *Different* = the
aim is reached another way. *Not built* = missing. How each part was tested is in [FEATURES.md](FEATURES.md).

## Feasibility in short

| Can Android do it? | Areas |
|---|---|
| Yes, with Android's own tools | text styles, checklists, tables, folders, tags, search, camera, recording, drawing, PDF, export, print, widget, tile, shortcuts, fingerprint |
| Yes, with extra parts inside the app | text in pictures (Tesseract), speech to text (sherpa-onnx), PDF text and export (PDFBox) |
| Only with a server | sync, ChatGPT and Claude, questions to your notes, reading handwriting |
| Only on Apple's side | Handoff, iMessage activity, Pages, Siri, Image Wand, Math Notes from Apple's Calculator |
| Left out on purpose | working on one note with other people (see 26) |

OriginOS on the Vivo can stop apps in the background, hide widgets behind its own list, and ask for extra
permissions. Jarvis Note therefore never relies on staying alive: recording uses a visible notification, sync uses
Android's job scheduler, and everything is saved at once.

## The 30 areas

Every row: what Apple does → what you do and see in Jarvis Note → how it is made → permission → what is missing.

### Writing ([guide](https://support.apple.com/guide/iphone/create-and-format-notes-iph1ac0b3a2/ios))

| # | Apple Notes | Jarvis Note | How | Permission | Missing |
|---|---|---|---|---|---|
| 1 | **New note.** First line is the title | Pencil button. Tap for the ways to begin, hold for an empty note. The title has its own field. *Built* | Saved 0.4 s after typing stops; an empty new note disappears | none | – |
| 2 | **Styles.** Title, heading, subheading, body, monospaced, quote; bold, italic, underline, strikethrough, highlight, colour | Format button opens a panel over the keyboard; Ctrl+B, I, U with a keyboard. *Built* | Styles inside one native text field | none | – |
| 3 | **Lists and indentation** | Bullets, dashes, numbers up to 6 levels. Enter continues, Enter on an empty line ends the list. *Built* | A style per line | none | – |
| 4 | **Checklists.** Sort ticked items down | Tap the box; "Sort ticked to the bottom" by hand or always; tick all, untick all, delete ticked; a To-do page over all notes. *Built* | Hold a box and drag to move a line with the lines below it; each list in a note is sorted on its own | none | – |
| 5 | **Tables** | Insert, type, Tab to the next cell, menus for rows and columns, copy as table. *Built* | Drawn as a card; up to 20 columns and 300 rows | none | No styles inside a cell |
| 6 | **Sections that collapse** | Tap the arrow next to a heading. *Built* | Lines below are hidden, not removed; search opens them | none | – |
| 7 | **Divider lines** | Plus menu. *Built* | – | none | – |
| 8 | **Links** to web pages, notes and sections ([guide](https://support.apple.com/guide/iphone/add-links-iph908d1558b/ios)) | "Link" for an address or a note; `>>` offers notes while typing. *Partly* | Notes are linked by their id, so renaming does not break them | none | No link to a section; typed addresses, phone numbers and dates are not recognised by themselves |
| 9 | **Find in note** | Find, next, previous, replace, replace all, also in tables. *Built* | – | none | – |
| 10 | **Maths** ([guide](https://support.apple.com/guide/iphone/enter-formulas-and-equations-iphb9c2b948f/ios)) | Type `12*3=` and the result appears; `price = 5` can be used below; `y = 5x + 3` offers a graph. Tap a result to copy or insert it, tap an error for the reason. *Partly* | Own calculator; each note has its own variables | none | Typed only, not handwritten; no units or currencies |

### Things inside a note

| # | Apple Notes | Jarvis Note | How | Permission | Missing |
|---|---|---|---|---|---|
| 11 | **Photos and videos** ([guide](https://support.apple.com/guide/iphone/add-photos-video-and-more-iph23f4d9aa9/ios)) | Take, choose several, view large, small or large in the note, save a copy, share, remove. *Built* | CameraX and Android's photo picker, which needs no access to the gallery; large photos can be saved smaller | Camera, when first used | Position is by line; no text beside a picture |
| 12 | **Document scanner** ([guide](https://support.apple.com/guide/iphone/scan-text-and-documents-iph653f28965/ios)) | Automatic or manual, corners by hand, straightened, turned, colour, grey, black and white, many pages, one PDF. *Built* | Own edge finder and straightening | Camera | – |
| 13 | **Scan text** and text in pictures | "Scan text", or "Copy text" on a picture; found by search. *Built* | Tesseract on the phone, English and Khmer, with a separate pass for each script | Camera for scanning | Khmer has errors: 3.5–8 % wrong letters in tests with clean pages, slanted Khmer mostly wrong. Objects in pictures are not recognised |
| 14 | **Recording** ([guide](https://support.apple.com/guide/iphone/record-and-transcribe-audio-iphbe11247b5/ios)) | Record, pause, resume, write while recording, waveform, jump, speed, rename, delete. *Built* | A service with a notification; the file is usable even after a crash | Microphone, notifications | Phone calls cannot be recorded; Android forbids it to apps |
| 15 | **Transcript** | English is built in; Khmer after a download of 293 MB. Tap a sentence to hear it, find, copy, insert. *Built* | sherpa-onnx on the phone, after recording | none | Not live while recording. Khmer: 15 % wrong letters in a test with clear speech, numbers often missing. Apple has no Khmer at all |
| 16 | **Summary of a recording** (Apple Intelligence) | "Summary and next steps" writes a summary and a checklist. *Built, needs your cloud* | Runs on your own Cloudflare account, off until you allow it | none | Never for private notes |
| 17 | **Drawing** ([guide](https://support.apple.com/guide/iphone/add-drawings-and-handwriting-iphd939f0a1c/ios)) | Pen, pencil, marker, highlighter, eraser, lasso (move, resize, colour, delete), ruler, pictures, zoom, paper. *Built* | Lines are kept as lines, so they stay sharp and can be changed | none | Straightening and correcting handwriting, scratch to erase, Image Wand |
| 18 | **Handwriting search** | "Read with AI" writes the words next to the drawing; after that search finds them. *Different* | Google's on-phone library was rejected: it reports usage to Google and its download could not be tested | none | Not by itself, needs your cloud. Khmer handwriting was not tested |
| 19 | **PDFs** ([guide](https://support.apple.com/guide/iphone/work-with-pdfs-iph8958dd125/ios)) | Open, zoom, pages, search, draw, highlight, sign, rename, share, save a copy. *Partly* | Drawings lie on top; the original file is not changed | none | Turning, cropping or adding pages in an existing PDF |
| 20 | **Other files** and the attachment browser | Any file; Word, PowerPoint, Excel and text files are searchable. Folders > Attachments shows everything by kind. *Built* | Text is read on the phone, up to 150,000 characters a file | none | Files other than pictures, PDF, sound and video open in another app |

### Keeping order

| # | Apple Notes | Jarvis Note | How | Permission | Missing |
|---|---|---|---|---|---|
| 21 | **Folders** ([guide](https://support.apple.com/guide/iphone/organize-in-folders-ipha61270292/ios)) | Folders in folders, colours, emoji, pin, move, rename; deleting asks what happens to the notes. *Partly* | – | none | Folders are moved by menu, not by dragging |
| 22 | **Pin, swipe, select, gallery, sort** | Swipe right to pin, left to Trash with Undo; hold to select; list or grid; by edited, created, title or by hand; grouped by date; hold and drag a note to another place or onto a folder. *Partly* | – | none | Oldest first |
| 23 | **Tags** ([guide](https://support.apple.com/guide/iphone/organize-with-tags-iphedddbfdf9/ios)) | `#name` anywhere; tag list with any or all; rename and delete. *Built* | Private notes have no tags, as in Apple Notes | none | Leaving out a tag is possible in Smart Folders only |
| 24 | **Smart Folders** ([guide](https://support.apple.com/guide/iphone/use-smart-folders-iphc43adabc2/ios)) | Filters for tags, dates, checklists, files, pins, folders; any or all. *Built* | Only a saved search, never a second copy | none | Turning a folder into a Smart Folder, which Apple cannot undo |
| 25 | **Search** ([guide](https://support.apple.com/guide/iphone/search-notes-iphb8628c6b8/ios)) | Titles, text, tables, tags, folders, text in pictures, PDFs, recordings and documents, file names; suggestions, recent searches, filters; the result names the file. *Built* | Own search, because Khmer has no spaces between words | none | Objects in pictures |

### Sharing, safety and settings

| # | Apple Notes | Jarvis Note | How | Permission | Missing |
|---|---|---|---|---|---|
| 26 | **Working together** ([guide](https://support.apple.com/guide/iphone/share-and-collaborate-iphe4d04f674/ios)) | *Not built.* A copy can be shared | It needs accounts for other people, invitations and rights on the server. That is a larger risk for private notes than it is worth for one person | – | All of it |
| 27 | **Export and print** ([guide](https://support.apple.com/guide/iphone/export-or-print-notes-iphdf551cfa2/ios)) | Text, Markdown, web page, PDF, print. *Built* | PDFs hold the whole note, also attached PDFs as pictures of their pages | none | – |
| 28 | **Locked notes** ([guide](https://support.apple.com/guide/iphone/lock-notes-iphf177bb154/ios)) | Password and fingerprint; text **and** files encrypted; locked again when you leave. *Built* | AES-256; no trace in the database after locking | Fingerprint | No way back without the password; the phone's own code cannot replace it |
| 29 | **Quick Notes, widget, lock screen** ([guide](https://support.apple.com/guide/iphone/use-quick-notes-iph5084c0387/ios)) | A small window from the tile, the widget, long press on the app symbol, or Share. *Built* | A quick note only adds. It never shows old notes | none | A button on the lock screen is up to OriginOS |
| 30 | **Recently Deleted, settings, accounts** ([guide](https://support.apple.com/guide/iphone/change-notes-settings-iph92579feda/ios)) | Trash for 30 days, Archive; look, letter size, paper, sorting, start in reading or writing; own cloud instead of iCloud, plus backup files. *Built* | – | none | Siri |

## Gestures and what they do

| Where | Gesture | Result |
|---|---|---|
| Any list | tap | opens the note where you left it |
| | hold and drag | moves the note onto a folder, or to another place when sorted by hand |
| | hold | selects it; tap more notes, then move, tag, pin, archive, delete |
| | swipe right / left | pin / Trash, with Undo |
| Pencil button | tap / hold | ways to begin / empty note |
| Folder | tap / hold | opens / rename, colour, move, hide from AI, delete |
| Note | tap the text | cursor there, keyboard opens |
| | hold a box or bullet and drag | moves the line |
| | tap a link, a result or a box | opens, explains, ticks |
| Picture, PDF, drawing | tap / menu on the card | opens / size, text, share, save, remove |
| Transcript | tap a sentence | plays from there |
| Drawing | one finger / two fingers | draws / moves and zooms |
| Back | – | saves; nothing asks whether to save |

A vibration confirms selecting, ticking and a finished swipe. Movements are short and stop if the phone's setting
"Remove animations" is on.

## What Apple Notes has and Jarvis Note does not

Working together, handwritten maths, handwriting search without the cloud, live transcript, call recordings, links to
sections, recognised dates and phone numbers, objects in pictures, page tools for PDFs, dragging folders,
oldest first, Image Wand, Siri.

## What Jarvis Note has and Apple Notes does not

Khmer (whole app, search, text in pictures, speech), text colours for every style, To-do page over all notes, notes
with emoji, Archive, search in Word, PowerPoint and Excel, backup files you can open without the app, questions to
all your notes, and ChatGPT and Claude with rights, activity list and undo.
