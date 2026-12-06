# File di prova ("golden") per reimplementazioni del lettore e dei calcoli

Servono a chi riscrive in un altro linguaggio (Android/Kotlin) la lettura
del `.skproj` e i calcoli sui dati: l'input è un `.skproj` vero, l'output
atteso è quello calcolato dal Python. Si generano con
`python tools/genera_golden.py progetto.skproj` (cartella `golden/<nome>/`)
e si ricontrollano con `python tools/genera_golden.py --verifica golden/<nome>`.

## Contenuto di `golden/CASSY_2Lo/`

| File | Cosa è |
| --- | --- |
| `CASSY_2Lo.skproj` | Progetto vero: 184 fotogrammi a 59,967 fps, 464x832, salti "1Lo" (74-98) e "2Lo" (126-147). È l'INPUT dei test |
| `CASSY_2Lo_chiavi_extra.skproj` | Lo stesso progetto con un campo sconosciuto (`campo_futuro`) in `project.json`, `config.json`, `manifest.json`, `jumps.json` e in ogni record dei fotogrammi. Un lettore corretto lo ignora e produce gli stessi risultati |
| `expected.json` | L'OUTPUT atteso, calcolato dal Python |

## Struttura di `expected.json`

- `fps`, `width`, `height`, `n_frames`, `project` (versione schema, nome video, data di creazione).
- `angle_names`: i 9 angoli, nell'ordine di `sk_prototype/angles.py`.
- `jumps[]`: `name`, `takeoff_frame`, `landing_frame`, `flight_time_s`, `height_cm`, `height_margin_cm`, `height_margin_pct`, `height_text` e `trajectory` (`points` = [fotogramma, x, y], `n_flight_frames`, `has_parabola`, `x_coef` = [vx, x0], `y_coef` = [a, b, c], `rms_px`, `fit_reason`).
- `frames[]`: per ogni fotogramma `frame_number`, `tracking_state`, `interpolated`, `angles` (gradi, `null` se non calcolabile) e `skate_point` ([x, y] o `null`).

Gli angoli sono calcolati sui keypoint "smoothed" quando il fotogramma è
stato interpolato, altrimenti su quelli grezzi (stessa regola dell'export).
`skate_point` è definito solo per fotogrammi `tracked`.

## Tolleranze

A parità di input (stessi keypoint già salvati nel `.skproj`) il Kotlin
deve riprodurre il Python quasi esattamente, perché sono solo calcoli:

| Grandezza | Tolleranza |
| --- | --- |
| Tempo di volo, altezza, margini | 1e-9 relativo |
| Angoli | 0,001 gradi |
| Punto dei pattini, punti della traiettoria | 1e-6 pixel |
| Coefficienti della parabola, `rms_px` | 1e-6 relativo |
| Valori `null` e testo (`height_text`) | identici |

Questa tabella NON vale per una nuova analisi sul telefono (modello e
ritaglio in Kotlin non danno numeri identici al bit): lì si misura lo
scarto mediano dei keypoint in pixel e il numero di fotogrammi con stato
diverso, con soglie da fissare dopo la prima misura.

## Regola sui campi sconosciuti

Un lettore ignora i campi che non conosce (in `project.json`,
`config.json`, `manifest.json`, `jumps.json`, nei record dei fotogrammi e
dentro `derived`) e usa i default per quelli che mancano. Rifiuta, o
avvisa l'utente, solo se `schema_version` è più alto di quello che conosce.
