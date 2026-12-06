# pattinaggio-android

App Android per l'analisi tecnica dei salti nel pattinaggio artistico (pose estimation Halpe-26, offline). Compagna dell'app Windows, con cui condivide il formato `.skproj`.

Stato: **passo 1** del piano tecnico (Fase 8): app minima "Misura modelli" che cronometra un modello ONNX sul telefono. Non fa ancora analisi.

## Come si ottiene l'APK

Ogni modifica caricata su GitHub avvia la compilazione (scheda **Actions**, flusso "Build APK"). A fine compilazione l'APK si scarica dalla sezione **Artifacts** dell'esecuzione (`apk-debug`), poi si copia sul telefono e si apre (serve consentire l'installazione da fonti sconosciute per l'app che lo apre).

## Come si usa "Misura modelli"

1. Sul PC Windows, doppio click su `PREPARA_MODELLI.bat` (nella cartella dell'app Windows): scarica le tre varianti dei modelli e le raccoglie in `modelli_per_telefono`.
2. Copia i file `.onnx` sul telefono (cartella Download).
3. Nell'app scegli backend (CPU, XNNPACK, NNAPI) e numero di thread, poi "Scegli un modello .onnx e misura".
4. Con "Copia i risultati" copi il testo e lo incolli nella chat.
