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
| **Recognition on a cropped frame region** | the guide frame is a framing hint, not a crop box. Cropping throws away the line context the parsers need (a volume label on the line above, a unit suffix) and would make the photo and the recognition disagree |
| Writing records directly | the existing form, precheck and mileage chain are the only write path; OCR must not gain a second one |
| Recognising the station's price table or the pump's total on the canopy | out of the product's question; only the receipt and the odometer carry the numbers the record needs |
| Cloud OCR | contradicts §8 |

---

## 2. Overall design

```
  camera / gallery
        │  Capture (one frame)
        ▼
  upright bitmap, downsampled to ≤ 2048 px
        │
        ▼
  ML Kit Chinese text recognition  ── low yield → shadow-lifted second pass
        │  raw text
        ▼
  OcrTextNormalizer      full-width → half-width, money / digit tokens, decimal repair
        │
        ├── ReceiptParser   → volume, amount candidates (kind + confidence), grade, date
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
| Preview and still capture share one `UseCaseGroup` viewport | otherwise the photo contains a wider or narrower field than the user framed, and the guide frame is a lie. `PreviewView.viewPort` is attached after the layout pass settles (`awaitPreviewLayout`, 1500 ms timeout) |
| Rotate by `ImageProxy.imageInfo.rotationDegrees`, then downsample to `2048` px on the long side | recognition does not need more pixels, and a 4000 px bitmap both slows ML Kit and stresses memory |
| Result page shows the whole image with `ContentScale.Fit` | a cropped or zoomed result makes the user doubt what was recognised |
| `PreviewView.ImplementationMode.COMPATIBLE` + `FILL_CENTER` | the in-app glass layers need a texture the blur backdrop can sample; the viewport keeps the capture range equal anyway |

### 3.2 Recognition and the shadow-lift second pass

`ChineseOcrEngine` holds one lazy `TextRecognition` client (Chinese recogniser). `recognize()` runs once; if the result carries fewer than `RICH_TEXT_THRESHOLD = 24` alphanumeric characters, it retries on a shadow-lifted copy (`scale 2.1`, `offset 38` per channel) and keeps whichever pass yields more text.

Reason: a dark instrument cluster is the dominant real-world failure. The digits exist but sit near pure black, the first pass returns almost nothing, and every downstream rule then looks like the rule's own fault. Lifting shadows costs one extra pass only when the first pass is already poor.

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

Ties inside one kind break on confidence. `bestAmount` is what the confirm sheet preselects; the rest stay visible as chips because the printed "order total" is frequently not what the user paid.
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
| `OdometerConfirm` | editable mileage, mileage candidate chips, primary "Continue" |
| `DateMismatch` | receipt date is not today: "backfill" (past) or "the recognised date is in the future, correct it if misread" (future) |
| `Error` | camera unavailable / no permission / image unreadable / nothing recognised, optionally with `suggestedMode` |

### 5.2 Candidate chips

Amounts and grades render as Miuix chips. A selected chip uses the 20% primary surface already used by the records cards, not a solid primary capsule: the sheet's bottom button is the primary action and a solid chip would compete with it. The grade toggle is a Miuix `Checkbox` inside its chip — the checkmark is the component's own state, so an unselected chip has no empty icon slot.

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

Fixed 286.dp frame height, `2.35 : 1` aspect ratio, mode pill under the frame, three controls (torch / shutter / gallery) in a bottom bar.

### 7.2 Landscape and wide windows

| Decision | Reason |
|---|---|
| Controls move to the trailing edge as a vertical column | a bottom bar would collide with the system gesture bar and waste the height the frame needs |
| The column is anchored, not distributed: shutter at the vertical centre, torch at the top aligned with the back icon, gallery mirrored at the same distance below | the three icons read as one line through the shutter; `SpaceBetween` over a short column bunches them at the middle |
| Torch top = back icon's top, obtained from `OcrTopBar` via `onBackIconBounds` | aligning to the visible icon rather than to a guessed inset survives density and font changes |
| Frame fills everything below the top bar, keeping `24.dp` to the pill | the frame is the subject; any slack above it is wasted height |
| Pill bottom = gallery button bottom | two independent "last row" elements otherwise end at different heights |
| Pill height `40.dp` (4 shell + 7 segment + 13sp text) | the earlier 48.dp reservation left an 8dp gap that was visible as uneven spacing |

Breakpoints: compact-height layout when height < 520.dp; wide content capped at 560.dp; edge inset 34.dp plus the navigation-bar thickness measured in the current orientation.

### 7.3 Scrim and scan line

The still capture covers the whole preview, so the frame is guidance, not a crop. The scrim is therefore a **20%** dim outside the frame with the frame interior punched out (`Path` + `EvenOdd`), plus one 2.dp white line travelling inside the frame (2200 ms, reverse). A 44% scrim implied "only inside counts" and was rejected; removing the scrim entirely loses the frame on a bright outdoor scene. The overlay sits below the controls so it never eats a tap.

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
| Camera | CameraX `1.7.0` (camera2, lifecycle, view) | preview viewport and torch control |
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
| `OcrParserTest` | receipt volume / amount kinds / grade, odometer kinds and evidence requirements, decimal repair |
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
├── ReceiptParser.kt          # volume, amount candidates, grade, date
├── OdometerParser.kt         # mileage candidates and kinds
├── OcrDocumentClassifier.kt  # receipt vs odometer by evidence count
└── OcrReceiptDatePolicy.kt   # today / past / future / unknown

app/src/main/java/com/llpop/koil/ui/screen/add/OcrScanDialog.kt   # capture page + confirm sheets
```