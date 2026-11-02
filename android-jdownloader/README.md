# LinkGrabber (Android)

Gestionnaire de téléchargements pour Android, **inspiré des fonctionnalités de JDownloader**
(capture de liens, paquets, file de téléchargement, reprise, segmentation). Application
originale : elle n'utilise ni le nom, ni le logo, ni les ressources de JDownloader et n'a aucun lien
avec ce projet.

- Package : `com.linkgrabber.app` — Kotlin, Jetpack Compose (Material 3), Room, OkHttp, coroutines/Flow
- `minSdk 26`, `targetSdk`/`compileSdk 35`

## Fonctionnalités

- **LinkGrabber** : collez une ou plusieurs URL (ou un texte contenant des URL, extraites par regex),
  bouton « Coller le presse-papiers », réception de liens via le menu *Partager* d'Android
  (`ACTION_SEND text/plain`). Chaque lien est vérifié (HEAD, puis requête `Range: bytes=0-0` si besoin) :
  nom du fichier (`Content-Disposition` ou chemin de l'URL), taille, statut en ligne / hors ligne,
  support des plages d'octets. Les liens sont regroupés en **paquets** renommables ; « Démarrer »
  les envoie dans la liste de téléchargements.
- **Analyse approfondie des pages** (réglage activé par défaut) : si un lien pointe vers une page HTML
  (`text/html`, `application/xhtml+xml`, ou type inconnu et URL sans extension de fichier), la page est
  téléchargée (5 Mo max, charset respecté, redirections suivies) et analysée avec Jsoup (`PageAnalyzer`,
  classe pure testée unitairement) : `<a href>` vers des fichiers (archives, vidéo, audio, images, documents…),
  `<img src>` / `srcset` (plus grand candidat), `<video>`, `<audio>`, `<source>`, `<track>`, `<embed>`, `<object>`,
  métadonnées `og:video` / `og:audio` / `og:image` / `twitter:player:stream` / `twitter:image`, `<link rel=image_src>`
  et URL de fichiers présentes dans les `<script>` inline (y compris échappées `\/`). Les URL relatives sont résolues
  selon l'URL finale ou `<base href>` ; `data:`, `blob:`, `javascript:`, `mailto:` et les pixels de suivi (≤ 2 px) sont ignorés.
  Les fichiers trouvés forment un **paquet nommé d'après le `<title>`** (à défaut, l'hôte), vérifiés avec 4 requêtes
  en parallèle maximum. Chaque ligne a une case à cocher, une catégorie (vidéo, audio, image, archive, document, autre),
  des filtres par catégorie et « Tout / Aucun » ; seules les lignes cochées sont démarrées. Par défaut tout est coché,
  sauf les images quand la page en contient plus de 20. Si rien n'est trouvé, la page reste dans la liste avec la
  note « Aucun fichier trouvé sur la page ». Le réglage **Profondeur d'exploration** (0 à 2, 0 par défaut) permet
  d'analyser aussi les pages HTML du même site liées depuis la page (50 pages au maximum, ensemble de pages déjà visitées).
- **Liste de téléchargements** : progression, vitesse, ETA, taille ; pause / reprise (HTTP `Range`),
  annulation, nouvel essai, suppression (avec option de supprimer aussi le fichier), tout démarrer / tout arrêter.
- **Moteur** : service au premier plan avec notification persistante (progression globale, bouton
  « Tout arrêter »), nombre de téléchargements parallèles configurable (3 par défaut), téléchargement
  **segmenté** (1 à 4 segments) quand le serveur accepte les plages, nouvelles tentatives automatiques
  avec délai croissant sur erreur réseau / 5xx, reprise après redémarrage de l'application
  (état dans Room), option **Wi‑Fi uniquement**, limite de vitesse globale.
- **Stockage** : les fichiers terminés sont copiés dans `Téléchargements/LinkGrabber/<paquet>/` via
  MediaStore (Android 10+) ; sur Android 8/9 ils vont dans le dossier externe propre à l'application.
  Boutons **Ouvrir** et **Partager** sur les fichiers terminés (URI `content://` / FileProvider).
- **Réglages** : téléchargements simultanés, segments par téléchargement, Wi‑Fi uniquement,
  limite de vitesse (Ko/s, 0 = illimitée), analyse approfondie des pages et profondeur d'exploration, extraction automatique des archives ZIP (`java.util.zip`,
  protégée contre le « zip slip »).
- Interface Material 3 claire/sombre (couleurs dynamiques sur Android 12+), **anglais (par défaut) et français**.

## Compiler

Prérequis : JDK 17, Android SDK (plateforme 35, build-tools 35.0.0). Créez `local.properties`
(ignoré par git) :

```properties
sdk.dir=/chemin/vers/android-sdk
```

puis, depuis `android-jdownloader/` :

```bash
./gradlew assembleDebug        # APK : app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest    # tests unitaires
```

Les tests couvrent l'extraction d'URL, l'analyse de pages HTML (`PageAnalyzer`, exploration), l'analyse de `Content-Disposition` / des noms de fichier,
le calcul des plages de segments et la protection contre le zip slip.

## Installer l'APK

- **Depuis GitHub Actions** : le workflow `.github/workflows/android-jdownloader.yml` construit l'APK
  de debug à chaque push sur la branche `jdownloader`. Ouvrez l'exécution dans l'onglet *Actions*,
  téléchargez l'artefact `linkgrabber-debug-apk`, décompressez-le et installez `app-debug.apk`
  (autorisez les sources inconnues sur l'appareil).
- **Depuis un poste de développement** avec un appareil/émulateur connecté en ADB :
  `./gradlew installDebug`.

## Limitations

- Pas de plugins pour hébergeurs premium / sites de partage, pas de gestion des captchas,
  pas de décryptage de conteneurs de liens (DLC, CCF…) : uniquement des liens HTTP/HTTPS directs.
- L'analyse de pages ne lit que le HTML reçu : les pages dont le contenu est généré par JavaScript
  (applications monopages, lecteurs vidéo chargés dynamiquement) ne peuvent pas être analysées sans WebView ;
  les liens de streaming `.m3u8` / `.mpd` sont ignorés et un `og:video` pointant vers un lecteur intégré n'est pas retenu.
- Extraction automatique : **ZIP uniquement** (pas de RAR, 7z, archives chiffrées ou multi-volumes).
- Le téléchargement segmenté dépend du support de `Range` par le serveur (sinon : flux unique, sans reprise).
- Authentification HTTP, cookies et proxies ne sont pas gérés.
- La limite de vitesse est globale (partagée entre tous les téléchargements).
- Le build de debug est signé avec la clé de debug ; aucune configuration de release / signature n'est fournie.
- Le projet a été compilé et testé unitairement, mais le comportement sur appareil réel n'a pas été
  validé automatiquement dans cet environnement (pas d'émulateur).
