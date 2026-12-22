# ADR-0030: Riconoscimento dei funghi con un modello sul telefono

- **Stato:** Accettato
- **Data:** 2026-12-08

## Contesto

M14 aggiunge il riconoscimento di un fungo da una foto. Un errore può uccidere: una *Amanita phalloides* presa per
una specie commestibile. In montagna il segnale manca spesso, proprio dove si raccoglie. Il progetto è una tesi
triennale: il modello si allena una volta su una GPU in cloud (Colab o Kaggle, la GPU del PC è AMD) e si valuta
con metriche che si possono difendere. Il catalogo del backend ha 11 specie con la fonte su ogni riga
(`R__mushroom_species.sql`).

## Decisione

- **Il riconoscimento non è mai un via libera.** L'app non dice mai "commestibile", nemmeno per una specie
  commestibile del catalogo. Mostra le tre specie più probabili con la confidenza, i sosia tossici di ognuna e
  sempre il rimando all'ispettorato micologico dell'ASL. Sotto una soglia di confidenza, scelta sui dati di
  validazione, risponde "non riconosciuto". Se una specie tossica compare tra le tre più probabili, l'avviso è in
  cima, qualunque sia la prima.
- **Inferenza sul telefono.** ONNX Runtime Mobile dietro un `expect`/`actual` in KMP (`MushroomClassifier`), con un
  modello piccolo in fp16 (8,7 MB). Funziona senza rete e la foto non lascia il telefono: niente da
  conservare né da cancellare con l'account.
- **Classi.** Sono le 100 specie più osservate nel Sud Italia (osservazioni verificate di iNaturalist in Calabria,
  Basilicata, Campania e Sicilia), più le specie del catalogo con abbastanza foto e le specie tossiche di
  `manifests/toxic_candidates.csv`, che entrano anche se poco osservate. Prima dell'addestramento ogni specie
  tossica deve avere una fonte in quel file; senza resta fuori. Il codice della classe è il nome scientifico in
  minuscolo con i trattini, come i codici del catalogo (`boletus-edulis`).
- **Dati.** Foto delle osservazioni verificate (`research grade`) di iNaturalist in Europa, con licenza CC0, CC BY o
  CC BY-NC, una foto per osservazione, al massimo 300 per specie, nella misura "medium" (lato lungo 500 px). Il
  manifesto `photos.csv` registra osservazione, autore, licenza e URL di ogni foto: il dataset si riscarica uguale
  e le attribuzioni si citano nella tesi. DF20 e FungiCLEF restano un'aggiunta possibile per le specie con poche
  foto.
- **Modello.** Transfer learning da una rete pre-addestrata su ImageNet, piccola e adatta al telefono
  (MobileNetV3-Large o EfficientNet-B0 da `timm`), ingresso 224×224. Prima si allena solo la testa, poi tutta la rete
  con un learning rate basso. Si esporta in ONNX in fp16. L'int8 era la prima scelta, ma con MobileNetV3 la
  quantizzazione dopo l'addestramento fa scendere il top-1 da 0,81 a 0,73 nel caso migliore e perde foto delle specie
  mortali, mentre il fp16 dimezza il file senza perdite (confronto in `GeoSentinel-ML`, F6, 09/12).
- **Valutazione.** Divisione in addestramento, validazione e test per osservatore, così le foto dello stesso autore
  non finiscono in parti diverse. Si misurano l'accuratezza top-1 e top-5, il richiamo medio per classe e
  soprattutto il richiamo delle specie mortali. La matrice di confusione si guarda sulle coppie pericolose (specie
  tossiche contro commestibili simili).
- **Codice separato.** Script, manifesti e notebook stanno nel repository `GeoSentinel-ML`; le foto e i modelli non
  vanno in git. Il backend serve la versione del modello e il file (da MinIO, URL firmato) con l'elenco delle
  classi, e le schede delle specie; l'app scarica il modello e lo aggiorna quando cambia la versione. Le versioni
  stanno nella tabella `mushroom_models` (una sola attiva, registrata e attivata da un ADMIN, rollback riattivando
  una versione precedente). Ogni classe ha almeno una **scheda ridotta** (nome scientifico, pericolosità e fonte):
  il catalogo completo resta per le specie con la scheda ISPRA sulla Calabria e la legge regionale, le altre
  classi hanno solo quello che una fonte dice, e la commestibilità non si espone mai dalla rotta del modello
  (09/12).

## Conseguenze

- Funziona offline e la foto resta sul telefono. In cambio il modello occupa qualche MB e va aggiornato con l'app o
  scaricato dal backend.
- Le foto sono soprattutto dell'Europa centrale e settentrionale: sul Sud Italia l'accuratezza può essere più
  bassa di quella misurata. Alcune specie tossiche hanno poche foto (*Amanita verna* e *Cortinarius orellanus* circa
  40): il loro richiamo va riportato a parte e non si nasconde nella media.
- Una specie fuori dalle classi viene comunque scambiata per una delle classi: la soglia e il "non riconosciuto"
  riducono il rischio ma non lo tolgono. Per questo l'app non dà mai un via libera.
- Le licenze CC BY-NC vietano l'uso commerciale: vanno bene per la tesi, non per un prodotto.
- La seconda opinione dal backend, con un modello più grande, resta fuori da M14: si valuta dopo, dietro una porta
  `MushroomClassifier` nel backend.
