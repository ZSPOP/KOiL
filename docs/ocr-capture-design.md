# KOiL Capture Assist Design (receipt / odometer OCR · on-device)

> Goal: read the four numbers a fill-up needs — volume, amount, grade, mileage — from a photo of the printed receipt or the odometer, on the device, and fill the form the user already knows.

---

## 1. Background and scope

### 1.1 Current state
- Adding a record means typing date, volume, payable amount, actual amount, grade and mileage. On a receipt the same numbers are printed twice (order total, discounted receivable, final payment), and the odometer reading is a long digit string; this is the slowest step of an otherwise three-tap flow.
- The app is local-first with no analytics, advertising or push SDK; the price database already talks to public endpoints, and the record form already validates date and mileage.

### 1.2 Goal
- One entry point in the add form's top bar: photograph the receipt or the odometer, confirm the parsed values, fill the form.
- Recognition runs entirely on the device, and the photo is never uploaded, cached or written to storage.
- Anything the user could type by hand stays possible: gallery import, camera denial and manual entry are all first-class.

### 1.3 Explicitly out of scope (decision + reason)

| Not doing | Reason |
|---|---|
| **Automatic frame capture** (`ImageAnalysis` at ~2 fps, recognise when the frame "looks right") | the user cannot tell when the shutter fired; a wrong frame is silently recognised and the confirm step becomes the only defence, while the preview keeps burning CPU. Manual shutter + one confirm is cheaper and more predictable |
| **Recognition on a sub-region of the frame** (a text box, the amount column) | the guide window is the capture rectangle, not a crop box inside it: the still is only trimmed to the window's own aspect ratio, so what was framed is what is recognised. Cropping to a detected region would throw away the line context the parsers need (a volume label on the line above, a unit suffix) and would make the photo and the recognition disagree |
| Writing records directly | the existing form, precheck and mileage chain are the only write path; OCR must not gain a second one |
| Recognising the station's price table or the pump's total on the canopy | out of the product's question; only the receipt and the odometer carry the numbers the record needs |
| Cloud OCR | contradicts §8 |

---

## 2. Overall design

```
  camera / gallery
        │  Capture (one frame)
        ▼
  upright bitmap, long edge ≤ 4096 px      ── 1600 px display copy for the sheet
        │
        ▼
  ML Kit Chinese text recognition  ── a field the sheet needs is empty → enhanced retry
        │  raw text, with rows rebuilt from the line boxes
        ▼
  OcrTextNormalizer      full-width → half-width, money / digit tokens, decimal repair
        │
        ├── ReceiptParser   → volume, fuel-row cost, amount candidates (kind + confidence), grade, date
        └── OdometerParser  → mileage candidates (TOTAL / UNKNOWN / TRIP / EXCLUDED)
        │
        ▼
  OcrDocumentClassifier   does the photo match the mode the user chose?
        │
        ▼
  confirm sheet → fill the add form   |   historical date → OcrBackfillDraft → backfill sheet
```

**Core idea: recognition, parsing and classification are three separate layers over plain `String`.** `data/ocr` has no Android dependency; the only platform code is the recogniser call and the Compose page. That is what makes the parsers unit-testable without a device.

---

## 3. Recognition pipeline

### 3.1 Capture and image preparation

| Decision | Reason |
|---|---|
| Preview and still share one 4:3 resolution strategy (`RATIO_4_3_FALLBACK_AUTO_STRATEGY` on both `Preview` and `ImageCapture`); the still is centre-cropped to the preview window afterwards (`cropToAspect`) | `PreviewView.viewPort` is read once at bind time, so any layout that settles later silently desynchronises the photo from what the user framed. Cropping against the window cannot drift, and the crop is a no-op whenever the two already agree — it logs when it is not a no-op |
| Recognise at the native long edge, `OCR_MAX_IMAGE_DIMENSION = 4096` px | a 12 MP frame is the only place a receipt's digits have enough pixels; reducing it before recognition is how a folded ticket's `285.12` came back as `284.27` |
| Keep a separate 1600 px display copy (`OCR_DISPLAY_MAX_DIMENSION`) for the confirm thumbnail and the glass sampling | otherwise the confirm step holds the 12 MP bitmap it has just recognised — some 48 MB of ARGB for a thumbnail |
| Resize, then rotate (`rotateTo`), on both the camera and the album path | one order of operations for both entry points, so the geometry the recogniser sees does not depend on where the bitmap came from |
| Result page shows the whole image with `ContentScale.Fit` | a cropped or zoomed result makes the user doubt what was recognised |
| `PreviewView.ImplementationMode.COMPATIBLE` + `FILL_CENTER` | the in-app glass layers need a texture the blur backdrop can sample; with the 4:3 strategy on both streams the fill does not change the capture range |

### 3.2 Recognition: one pass, and a deliberate retry

`ChineseOcrEngine.recognize()` runs exactly one pass over the frame at its own size. A second pass exists, but it is the page's decision rather than the engine's: `OcrRetryPolicy` asks whether the confirm sheet would open with a field empty — `receiptNeedsRetry` (no amount candidate, or no volume) and `odometerNeedsRetry` (no candidate survived the line filters) — and only then does `recognizeEnhanced` run, on a copy whose greyscale is stretched between the frame's 2nd and 98th luminance percentile and then reduced to `ENHANCED_MAX_DIMENSION = 2048` px. The retry replaces the first pass only when `receiptScore` / `odometerScore` says it delivered more; a pass that reads less never wins.

Reasons:

- A folded thermal receipt throws a bright band across the amount column, and a dark cluster prints digits close to pure black. Both stay readable to the eye and nearly invisible to the recogniser, and stretching the range the frame already uses turns the paper white and the print black without inventing detail — the mapping is linear and monotone, so a digit that was there is still in the same place afterwards.
- Percentiles instead of min and max, so one blown highlight or a black corner cannot flatten the whole ticket; `MIN_LUMA_RANGE` keeps a nearly uniform frame from being amplified into noise.
- The 2048 px reduction is the anti-moiré step for a photographed screen: averaging the frame down dissolves the panel's pixel grid, which otherwise prints a rippled texture over every glyph.
- Keeping the decision outside the engine means a ticket that was fully read is never processed twice, and the rule is unit-testable without a camera (`OcrRetryPolicyTest`).

`ChineseOcrEngine.layoutText()` then rebuilds visual rows from the line boxes before anything parses the text (see `OcrTextLayout`): ML Kit reports every line with its bounding box but emits them in its own order, and a label split from its amount is what makes the same photo pair differently on two runs.

### 3.3 Normalisation

`OcrTextNormalizer` is deliberately small and mechanical: full-width digits and punctuation to half-width, Chinese decimal separators and stray spaces inside a decimal repaired, money tokens and digit-like tokens extracted with their ranges, per-line normalisation.

### 3.4 Parsing: receipt

- **Volume** comes from a line that pairs a volume label (L, litre, and the localized labels the app already ships) with a decimal, keeping only `0.5–500` L so a printing artefact cannot become a volume; the source line is kept for the candidate UI only.
- **Amount candidates** are not "every number on the receipt". Each candidate carries a `ReceiptAmountKind`, and the ranking is explicit:

| Kind | Priority | Meaning |
|---|---|---|
| `FINAL_PAID` | 3 | final payment |
| `DISCOUNTED_RECEIVABLE` | 2 | discounted receivable |
| `GROSS_ORDER` | 1 | order total |
| `UNKNOWN` | 0 | an amount with no label support |

Ties inside one kind break on confidence, and a figure the ticket prints twice gains a small bonus for the repetition (`REPEAT_BONUS`, capped at `CORROBORATION_CEILING = 0.98` so repetition never overrules the fuel-row rule below). `bestAmount` is what the confirm sheet preselects; the rest stay visible as chips because the printed "order total" is frequently not what the user paid.

- **Fuel cost** is what the record actually needs, and it is not the order total: a station receipt also sells water and tissues, so the paid amount covers goods that never enter the log. `findFuelCost` therefore reads the fuel row's own amount and prorates a whole-order discount onto it, producing `fuelCost` at `FUEL_COST_CONFIDENCE = 0.99` (the highest rank, above every label). Two guards protect that rank: the row's amount must satisfy `volume x unit price = row amount` within `max(0.1, volume x 0.02)`, and a grade mark or the volume itself is never read as the line's money — both were how a fold across the amount column turned `299.88` into `284.27` and let it win.
- **Grade marks and volumes are not amounts**: `92#`, `0#` and a `12.50L` figure are excluded from candidate generation before ranking, so the amount column is not polluted by the row that carries the volume.
- **Grade** is read from the grade token (`92#`, `95#`, `0#` and the like) on a line that also carries a fuel or volume word, never from a bare two-digit number.
- **Date** is parsed when present, then classified by §6.

### 3.5 Parsing: odometer

A number becomes a candidate only when its line qualifies, so a bare number is never enough however large it is:

| Line | Eligible? |
|---|---|
| classified `TOTAL` or `TRIP` (label present) | yes |
| unlabelled but carrying a mileage unit (`km`) | yes, as `UNKNOWN` |
| classified `EXCLUDED` (consumption `L/100km`, speed `km/h`, service intervals) | never |
| anything else | no |

A label alone on a line applies to the value printed underneath it, which is how clusters that print `ODO` above the digits are read. Scoring starts at `0.45` and adds or subtracts by kind, unit and plausibility:

| Signal | Nudge |
|---|---|
| `TOTAL` | +0.34 |
| mileage unit on the line | +0.08 |
| whole number ≥ 1000 | +0.08 |
| `TRIP` | −0.24 |
| `EXCLUDED` | −0.42 |
| `previousMileage` delta in 0–2000 | +0.14 |
| delta in 2000–10000 | +0.05 |
| delta negative (below the last fill-up) | −0.22 |

The score is clamped to `0.05–0.98`. Candidates are listed `TOTAL` first, then by confidence, and capped at 6; `best` is the highest-confidence candidate among the non-`EXCLUDED` ones. A fill-up reading cannot be below the last one, so a lower reading is still shown but not preselected.

---

## 4. Type safety: the document classifier

### 4.1 Why a classifier exists

The user picks a mode before shooting, and the mode decides which parser runs. A receipt parsed as an odometer yields a plausible-looking mileage; an odometer parsed as a receipt yields a plausible-looking amount. Both are worse than "I could not read this", because they look like success.

### 4.2 Decision rule

`OcrDocumentClassifier.classify(rawText)` counts evidence items per side and decides:

| Condition | Result |
|---|---|
| receipt evidence ≥ `STRONG_EVIDENCE` (= 2) **and** odometer evidence empty | `RECEIPT` |
| odometer evidence ≥ `STRONG_EVIDENCE` **and** receipt evidence empty | `ODOMETER` |
| anything weaker, or evidence on both sides | `UNKNOWN` |

"Evidence" is a closed set of signal kinds (amount-with-label, volume-with-unit, grade token, receipt header words; total/trip label, km unit, reading-shaped long digits, cluster words). One item is one vote; a label that appears twice on the same receipt still counts once.

### 4.3 Why not a single signal

A receipt prints `km` in the station address, and a cluster prints currency-shaped numbers for fuel cost. Either signal alone flips the type. The rule therefore requires strength on one side **and** silence on the other: `UNKNOWN` is a legitimate outcome, and the UI's answer to it is a neutral "this does not look like either" plus a one-tap mode switch — never a claim about what the photo is.

### 4.4 Ordering with the parsers

The parser's exclusion rules must not erase evidence the classifier needs. A line excluded from *candidate generation* (a service interval, a trip slot) can still be evidence of "this is a cluster". The classifier therefore reads the raw text, not the parser output, and `isFuelConsumptionLine` exists so a consumption line (`L/100km`) is counted as cluster evidence rather than dropped.

---

## 5. Confirmation and write-back

### 5.1 States

`OcrPhase` is a closed set of five states, one screen each:

| Phase | Screen |
|---|---|
| `Camera` | live preview, guide frame, mode pill, shutter / torch / gallery |
| `ReceiptConfirm` | editable volume and amount, amount candidate chips, grade chip, primary "Continue" |
| `OdometerConfirm` | editable mileage, mileage candidate chips, primary "Continue"; when nothing was prefilled but candidates exist, a line says the reading was not clear enough rather than leaving the field blank without a reason |
| `DateMismatch` | receipt date is not today: "backfill" (past) or "the recognised date is in the future, correct it if misread" (future) |
| `Error` | camera unavailable / no permission / image unreadable / nothing recognised, optionally with `suggestedMode` |

### 5.2 Candidate chips

Amounts and grades render as Miuix chips on `combinedClickable`. A selected chip keeps the secondary emphasis the records cards use — a 20% primary fill, a 1 dp border at 45% primary and primary content colour, never a solid primary capsule — because the sheet's bottom button is the primary action and a solid chip would compete with it. An unselected chip is the field background with the control border and white text. The grade toggle is a Miuix `Checkbox` inside its chip — the checkmark is the component's own state, so an unselected chip has no empty icon slot.

Three behaviours hang off the chip:

- **Long-press prints the receipt row** an amount was read from ("Printed row: …"). This is the difference between a mispaired label ("discounted receivable 299.00") and a misread digit, and it is visible on the spot instead of being inferred from the ranking.
- **A chip can be disabled.** When no grade was read, the option stays on screen as a disabled "Also fill grade" chip with one sentence underneath, rather than disappearing and leaving the user with no way to learn the option exists.
- **A selected chip is not re-selected by echo.** See §5.5.

### 5.3 Session: receipt then odometer

One fill-up needs two objects. After a receipt is confirmed, "Continue" moves to the odometer instead of closing; the receipt result is held in the session and both are applied together ("Fill both"), or the user ends the session early with "Receipt only" / "Mileage only". The alternative — two separate scans from the top — makes the user re-enter the flow and risks mixing results from two different fill-ups.

### 5.4 Write boundary

`onApplyResult(volume, amount, grade, mileage)` is hosted by `MainScreen` and writes through the existing setters (`setOilAmount`, `setActualAmount`, `setOilGrade`, `setMileage`), skipping blanks, one field at a time. A backfill request does not touch the form at all: it closes the capture page, switches to the records tab and hands over an `OcrBackfillDraft`. OCR never constructs a record, never bypasses precheck, and never touches the mileage chain. Re-entering the form always shows the OCR values as ordinary editable field content.

### 5.5 Edit field echo

`EditField` collects its text snapshot once for its lifetime, so the callback must be read through `rememberUpdatedState`. With a captured lambda, a chip write was immediately echoed back with the previous value, which cleared the chip's own selection — the "tap twice" symptom. This fix lives in the shared field, not in the OCR page.

---

## 6. Historical receipts and the date policy

`classifyReceiptDate(value, today)` returns one of four kinds:

| Kind | Behaviour |
|---|---|
| `TODAY` | normal fill of the add form |
| `PAST` | the values become an `OcrBackfillDraft`; the records page opens the backfill sheet prefilled, with that receipt's date |
| `FUTURE` | same draft path, with copy that says the date looks misread and can be corrected in the picker. A misrecognised digit must not be silently dropped |
| `UNKNOWN` | treated as today |

The backfill sheet remains the only writer and validator for historical entries. Opening backfill from month detail passes that month's key, so the sheet starts at that month's last day instead of today (`initialBackfillDate`).

---

## 7. Capture page layout

### 7.1 Portrait

The guide window is the captured 4:3 stream turned on its side — 3:4 — taking the largest rectangle of that shape the free area allows (`height = min(availableWidth / 0.75, availableHeight)`), centred horizontally and then pushed down by `14.1.dp`: the system camera on the same device anchors its 3:4 window about 13 dp lower, and a centred one reads high. The window paints its own black, so a `PreviewView` that has not drawn a frame yet cannot let the page behind it show through.

Below the window, in one column: the mode row (the records page's own segmented control, width capped at `250.dp` so it does not stretch wider than one control needs), a `16.1.dp` gap, then the shutter row — album capsule at `48.dp`, shutter at `72.3.dp` with a `60.9.dp` inner disc and a `3.1.dp` ring, torch capsule at `48.dp` pulled about 15 dp in from the mirrored spot so the shutter keeps the exact centre. Row inset `43.dp`, bottom `62.dp` plus the gesture inset; both rows land on the lines the system camera uses on the reference device.

### 7.2 Landscape and wide windows

| Decision | Reason |
|---|---|
| Controls move to the trailing edge as a vertical column once the height is under `520.dp` | a bottom bar would collide with the system gesture bar and waste the height the window needs |
| The column is anchored, not distributed: shutter at the vertical centre, torch at the top aligned with the back icon, album mirrored at the same distance below | the three icons read as one line through the shutter; `SpaceBetween` over a short column bunches them at the middle |
| Torch top = back icon's top, obtained from `OcrTopBar` via `onBackIconBounds` | aligning to the visible icon rather than to a guessed inset survives density and font changes |
| The window keeps the captured 4:3 shape: full height, width `height x 4/3`, starting `135.4.dp` in from the start edge — the portrait top gap rotated 90 degrees | landscape is the portrait column rotated, so the window keeps its aspect and sits where the portrait one does; capped by the space left of the control column, so it can never run under the controls |
| The top bar and the mode pill float over the window instead of taking height from it | any reserved strip above the window would make it shorter than the capture, which is the one thing the guide must not do |
| The pill is centred on the window, keeping the portrait width ceiling and the portrait bottom margin | it is one control floating over the picture, the same way the portrait pill is centred under the portrait window |
| Column width `82.dp`, trailing margin `62.dp` plus the larger of the bottom and end gesture insets | the trailing margin has to read like the portrait bottom margin, and landscape puts the gesture bar on a different edge |

Breakpoints: wide content (`>= 600.dp`) capped at `560.dp`; compact height (`< 520.dp`) switches to the side column. The caption inside the window is centred in both orientations.

### 7.3 Frame decoration: corner brackets and one sweeping beam

There is no scrim. The window is exactly the 4:3 rectangle that gets captured, the page around it is black, and dimming "outside the frame" would have meant dimming the photo the user keeps. What marks the window instead is drawn on the picture:

| Element | Shape |
|---|---|
| Corner brackets | four rounded brackets in place of square elbows: `28.dp` inset, `26.dp` arms, `3.dp` stroke, `14.dp` corner radius, round caps. One stroke per corner (arm — quarter arc — arm), so the join is a curve rather than a cut. Inset and radius are the same in both orientations, so the window reads identical portrait and landscape |
| Sweeping beam | a `1.dp` core at 55% primary with a `7.dp` halo at 14%, inside a `44.dp` wake at 22% that flips to the side it came from, travelling between the corner marks' vertical arms (`48.dp` inset) at `2400 ms` per pass — `4800 ms` for the round trip — with both ends feathered over 22% so it never starts or stops on a hard cut |

The beam is an aiming aid, never a boundary: it spans exactly the space between the brackets' vertical arms, and its own left and right ends dissolve, so it cannot be read as another frame edge. Decorations sit under the controls, so they never eat a tap.

An earlier revision of this page used a 20% scrim with the interior punched out plus a 2.dp white line; both went away with the 2.35:1 frame, because the window had become the capture rectangle and the scrim was dimming the picture rather than pointing at it.

---

## 8. Privacy

| Property | Implementation |
|---|---|
| No upload | the recogniser is the bundled ML Kit model; there is no network call in `data/ocr` or the capture page |
| No stored photo | the bitmap is captured in memory, recognised and dropped; nothing is written to the cache or the gallery |
| No new storage | OCR adds no Room table, no DataStore key and no schema version |
| No background use | the camera is bound only while the capture page is composed, and unbound on dispose |

---

## 9. Dependencies, size and build

| Item | Choice | Note |
|---|---|---|
| Camera | CameraX `1.7.0` (camera2, lifecycle, view) | one 4:3 resolution strategy on preview and still, torch control |
| Recognition | ML Kit Chinese text recognition `16.0.1`, model bundled | bundled, not the Play-Services download path, so the first capture works offline |
| GMS artifact | `play-services-mlkit-text-recognition-chinese:16.0.2` declared explicitly | the bundled artifact pins an older transitive patch; declaring it keeps the shared component current |
| R8 | `-keep class com.google.mlkit.**`, `com.google.android.gms.internal.mlkit_vision_text**`, `com.google.firebase.components.**` | without the keeps, shrinking leaves the registrar in place while removing the component graph, which surfaces as an internal `NullPointerException` on `getClient()` |
| ABI | release `arm64-v8a` only | the model ships inside the APK; a multi-ABI release would carry it several times. Debug keeps every ABI for emulators |
| Permission | `android.permission.CAMERA` + `uses-feature` camera / autofocus `required="false"` | capture is an assist; a device without a camera must still install the app |

---

## 10. Failure surface

| Case | Copy | Action offered |
|---|---|---|
| Camera permission denied | camera unavailable, gallery still works | grant, or open settings |
| Camera held by another app | camera unavailable | close the other app, or choose a photo |
| Image undecodable | could not read this photo | retake / choose another |
| No text recognised | recognition failed | retake |
| Text but no usable numbers | mode-specific: no amount or volume / no mileage | retake, or switch mode |
| Photo does not match the mode | "this looks like an odometer / a receipt" | switch mode, or retake |

Rules the copy follows: the body never repeats the title, the middle line names the object for the current mode, and a generic failure never asserts what the image is.

---

## 11. Test surface

| Suite | Covers |
|---|---|
| `OcrParserTest` | receipt volume / fuel row / amount kinds / grade, odometer kinds and evidence requirements, decimal repair |
| `OcrRetryPolicyTest` | the retry fires only when a sheet field would be empty, and the richer pass wins the comparison |
| `OcrTextLayoutTest` | bounding boxes → visual rows, including a label split from its amount |
| `OcrDocumentClassifierTest` | threshold rule, both-sides evidence → `UNKNOWN`, exclusion not erasing evidence |
| `OcrReceiptDatePolicyTest` | today / past / future / unparsable |
| `BackfillInitialDateTest` | month key → that month's last day, current month → today, invalid key → today |

The Compose page itself is covered by real-device checks (portrait and landscape, camera denial, gallery import, historical receipt), not by unit tests.

---

## 12. Files

```
app/src/main/java/com/llpop/koil/data/ocr
├── OcrModels.kt              # field, candidate and result types; amount priority
├── OcrTextNormalizer.kt      # width, decimal and token normalisation
├── OcrTextLayout.kt          # line boxes → visual rows, so a label keeps its amount
├── OcrRetryPolicy.kt         # whether a second pass is worth paying for, and which pass wins
├── ReceiptParser.kt          # volume, fuel-row cost, amount candidates, grade, date
├── OdometerParser.kt         # mileage candidates and kinds
├── OcrDocumentClassifier.kt  # receipt vs odometer by evidence count
└── OcrReceiptDatePolicy.kt   # today / past / future / unknown

app/src/main/java/com/llpop/koil/ui/screen/add/OcrScanDialog.kt   # capture page + confirm sheets
```