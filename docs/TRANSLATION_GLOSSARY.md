# KOiL Translation Glossary

Baseline: main at `c0907aa` (1.1.7). Every batch (B1–B5) must use exactly these renderings; the reviewer checks for drift.

## Domain terms

| Chinese term | English rendering | Notes |
| --- | --- | --- |
| 搁浅窗口 | stranded window | A window whose adjustment never landed; also "stranded" for the state itself |
| 调价窗口 | price-adjustment window | The 10-workday window; never "price window" alone |
| 窗口日 | window day | The day an adjustment takes effect |
| 生效日 | effective date | |
| 派生指标 | derived metrics | Values computed from records, not stored |
| 舍入口径 | rounding policy | The single rounding rule shared by all call sites |
| 备份恢复 | backup/restore | Always paired, in that order |
| 底栏 | bottom bar | Floating navigation bar; "navigation rail" for the wide-screen variant |
| 玻璃材质 | glass material | |
| 模糊 | blur | |
| 三语 | trilingual | zh-CN / zh-TW / en |
| 单测 | unit test | |
| 加油记录 | fuel record | |
| 油耗 | fuel consumption | Never "oil consumption" |
| 异常油耗 | abnormal consumption | The threshold flag |
| 里程 | mileage | |
| 油号 | fuel grade | 92/95/98 |
| 油价 | fuel price | |
| 锚点 | anchor | Anchor price for the province |
| 墓碑 | tombstone | Cloud-sync deletion marker |
| 撤销标记 | revival marker | Re-entry of a deleted record |
| 以云端为准 | cloud wins | Restore direction that takes the cloud snapshot as truth |
| 快照 | snapshot | |
| 节流 | throttle | Rate limiting; never "throttling check" |
| 冷启动 | cold start | |
| 首页 | home page | |
| 录入 | add record | The Add tab / entry flow |
| 总览页 | overview page | |
| 设置页 | settings page | |
| 偏差阈值 | deviation threshold | |
| 同步流水 | sync entries | The diagnostics list, not "logs" |

## Structural conventions

- Section banners keep their shape: `// ---- Topic (key-name) ----`.
- KDoc keeps `/** */`, leading ` * `, `@param` / `@return` / `[Symbol]` links and `**bold**` untouched; link targets stay verbatim.
- Numbers, units, thresholds, key names and protocol fields are copied character for character.
- Real file paths whose names are Chinese (e.g. `docs/KOiL云同步设计.md`) stay verbatim: they are identifiers, not prose.
- Inline trailing comments use the same style as the original: `// Sentence.` with the code untouched.
