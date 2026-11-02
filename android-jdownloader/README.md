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

## Médias (yt-dlp)

Le téléchargement de médias s'appuie sur [yt-dlp](https://github.com/yt-dlp/yt-dlp) (domaine public, Unlicense) intégré via la
bibliothèque [youtubedl-android](https://github.com/yausername/youtubedl-android) (`io.github.junkfood02.youtubedl-android:library`,
`:ffmpeg`, `:aria2c`, version 0.18.1 ; Python, yt-dlp, FFmpeg et aria2c sont embarqués dans l'APK). Le code d'intégration de
LinkGrabber est écrit pour ce projet.

- **Initialisation** : `YoutubeDL`, `FFmpeg` et `Aria2c` sont initialisés une seule fois, hors du thread principal, dans
  `LinkGrabberApp` (`YtDlpManager`). Le premier démarrage décompresse Python/yt-dlp (quelques secondes) ; en cas d'échec,
  le message d'erreur est affiché (message + section yt-dlp des Réglages) et les liens retombent sur le chemin générique.
- **Quand yt-dlp est utilisé** : liens `youtube.com` / `youtu.be` / `music.youtube.com` / `soundcloud.com` directement ;
  pour tout autre lien, **seulement si** le contrôle « fichier direct » aboutit à une page HTML et que le réglage
  *Utiliser yt-dlp pour les autres sites* est activé (par défaut). Si yt-dlp répond « Unsupported URL », l'analyse
  approfondie des pages habituelle prend le relais.
- **Métadonnées** : `yt-dlp --dump-single-json --flat-playlist` (titre, auteur, durée, miniature, formats, entrées de playlist,
  200 entrées au maximum), analysé par `YtDlpInfoParser`. Une playlist donne un paquet avec un élément par vidéo (infos « plates »,
  sans requête par élément).
- **Choix de format par élément** (menu dans le LinkGrabber, et « Format pour tous » pour un paquet) : meilleure vidéo+audio (mp4),
  plafonds 2160/1440/1080/720/480 (`-S res:N`), meilleur audio → mp3 ou m4a (`-x --audio-format`), audio original (opus, sans
  conversion), ou **format personnalisé** (`-f <expression>`, passé comme un seul argument, jamais via un shell).
- **Réglages → Médias (yt-dlp)** : mode par défaut (vidéo/audio), format audio par défaut, résolution maximale, intégration des
  métadonnées et de la miniature, sous-titres (+ langues), SponsorBlock (retrait des segments sponsor/autopromo/interaction,
  **désactivé par défaut**), aria2c (expérimental, désactivé par défaut). Section **yt-dlp** : version embarquée, bouton
  *Mettre à jour yt-dlp* (canal stable) et option *Mise à jour automatique au démarrage (hebdomadaire)* (désactivée par défaut,
  respecte « Wi‑Fi uniquement »).
- **Moteur** : nouveau type de téléchargement `MEDIA` (Room v2 → v3, trois colonnes nullables `kind`, `ytdlpOptions`,
  `thumbnailUrl` ; aucune donnée supprimée). yt-dlp s'exécute via `YoutubeDL.execute()` dans `cacheDir/ytdlp-dl/<id>/`
  (`-o "%(title).200B [%(id)s].%(ext)s" --no-mtime`) ; progression, ETA et vitesse (lue dans la ligne de sortie) alimentent la
  ligne de la liste et la notification ; le nombre de téléchargements parallèles est respecté. **Pause** = arrêt du processus
  (`destroyProcessById`), **Reprendre** = nouvelle exécution avec `--continue` ; **Annuler/Supprimer** efface les fichiers partiels.
  À la fin, les fichiers sont copiés dans `Téléchargements/LinkGrabber/<paquet>/`. La limite de vitesse globale est répartie entre
  les processus actifs (`--limit-rate`).

> **Responsabilité** : vous êtes seul responsable du respect des conditions d'utilisation des sites et du droit d'auteur.
> N'utilisez la fonction média que pour des contenus que vous avez le droit de télécharger (vos propres contenus, licences
> libres, domaine public, autorisation du titulaire). Les auteurs de LinkGrabber déclinent toute responsabilité en cas d'usage illicite.

## Modules par site

Un **module** (`SitePlugin`, dossier `engine/plugins/`) sait résoudre les liens d'un site précis. Dans le
LinkGrabber, avant la résolution générique et l'analyse approfondie, si l'URL correspond à un module activé,
c'est lui qui est utilisé : ses fichiers forment un paquet nommé d'après le titre renvoyé, puis sont vérifiés
(taille, en ligne) par le résolveur habituel quand la taille est inconnue. Si le module échoue, l'application
retombe sur le chemin générique et affiche l'erreur du module en note. Un module peut aussi renvoyer des
**en-têtes HTTP supplémentaires** par fichier : ils sont stockés avec le téléchargement (colonne `headers` de
Room, migration 1 → 2 sans perte de données) et envoyés à chaque requête.

*Réglages → Modules par site* liste les modules avec un interrupteur (activés par défaut) et leurs options.

- **SoundCloud** (`soundcloud.com`, `m.soundcloud.com`, `on.soundcloud.com`) : titre, set/playlist ou page
  « Titres » d'un utilisateur. **Seuls les téléchargements activés par l'artiste** sont proposés
  (`downloadable == true` et `has_downloads_left != false`) : le module appelle `/tracks/{id}/download`, qui
  renvoie le fichier original fourni par l'artiste (nom « Artiste - Titre.ext »). Les titres sans
  téléchargement autorisé sont listés décochés, non démarrables, avec la note « L'artiste n'a pas activé le
  téléchargement pour ce titre » ; leurs flux (progressifs, HLS, contenu Go+ chiffré) ne sont **jamais**
  récupérés ni décodés. Le `client_id` est lu dans l'option « Client ID SoundCloud » si elle est renseignée,
  sinon détecté dans les scripts `a-v2.sndcdn.com/assets/*.js` de la page (mis en cache, rafraîchi une fois sur
  401/403). Option facultative « Jeton OAuth SoundCloud » (votre propre compte) : en pratique SoundCloud
  répond 401 à `/download` avec un simple `client_id` anonyme, un jeton est alors nécessaire.
- **Média (yt-dlp)** (`YtDlpPlugin`, voir la section ci-dessous) : YouTube, YouTube Music, SoundCloud et, pour les
  autres sites, toute page web qui n'est pas un fichier direct. Il remplace l'ancien module YouTube (qui ne faisait
  qu'afficher une note). Le module SoundCloud d'origine est conservé mais **désactivé par défaut** (yt-dlp est enregistré
  avant lui) ; il se réactive dans *Réglages → Modules par site*.

### Ajouter un module

1. Créer une classe implémentant `SitePlugin` (`id`, `displayName`, `matches(HttpUrl)`, `resolve(url, ctx)`)
   dans `engine/plugins/`. `resolve` renvoie `PluginResult.Found(titre, items)`, `Unsupported(raison)` (affichée
   telle quelle, sans repli générique) ou `Failed(erreur)` (repli générique). Les textes visibles passent par
   `ctx.strings` (ressources EN/FR) ; les options éventuelles se déclarent via `options`.
2. L'ajouter à la liste `PluginRegistry.plugins`. Mettre le parsing dans des fonctions pures pour le tester
   unitairement (voir `SoundCloudParserTest`).

## Compiler

Prérequis : JDK 17, Android SDK (plateforme 35, build-tools 35.0.0). Créez `local.properties`
(ignoré par git) :

```properties
sdk.dir=/chemin/vers/android-sdk
```

puis, depuis `android-jdownloader/` :

```bash
./gradlew assembleDebug        # APK : app/build/outputs/apk/debug/app-<abi>-debug.apk (+ app-universal-debug.apk)
./gradlew testDebugUnitTest    # tests unitaires
```

### APK par ABI (splits)

Python, yt-dlp, FFmpeg et aria2c sont des bibliothèques natives volumineuses (plusieurs dizaines de Mo par architecture).
Le build produit donc **un APK par ABI** (`armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64`) **plus un APK universel**
(`app-universal-debug.apk`, toutes architectures, environ quatre fois plus gros). Choisissez l'APK de votre appareil :
`arm64-v8a` pour presque tous les téléphones récents, `armeabi-v7a` pour les anciens appareils 32 bits, `x86`/`x86_64`
pour les émulateurs ; en cas de doute, l'APK universel fonctionne partout. Les bibliothèques natives sont extraites sur le disque à l'installation (`packaging.jniLibs.useLegacyPackaging = true`),
comme l'exige youtubedl-android pour exécuter ses binaires.

Les tests couvrent la construction des options yt-dlp (vidéo plafonnée, mp3, m4a, opus, format personnalisé, sous-titres,
SponsorBlock, limite de débit), l'analyse de la vitesse/progression dans les lignes yt-dlp, la conversion du JSON `--dump-single-json`
(fixtures réalistes, sans réseau) en modèle, l'extraction d'URL, l'analyse de pages HTML (`PageAnalyzer`, exploration), l'analyse de `Content-Disposition` / des noms de fichier,
le calcul des plages de segments et la protection contre le zip slip.

## Installer l'APK

- **Depuis GitHub Actions** : le workflow `.github/workflows/android-jdownloader.yml` construit l'APK
  de debug (un APK par ABI + un universel) à chaque push sur la branche `jdownloader`. Ouvrez l'exécution dans l'onglet *Actions*,
  téléchargez l'artefact `linkgrabber-debug-apks`, décompressez-le et installez l'APK correspondant à votre
  architecture (voir « APK par ABI »), ou `app-universal-debug.apk` (autorisez les sources inconnues sur l'appareil).
- **Depuis un poste de développement** avec un appareil/émulateur connecté en ADB :
  `./gradlew installDebug`.

## Limitations

- Pas de modules pour hébergeurs premium / sites de partage (hors ce que gère yt-dlp), pas de gestion des captchas,
  pas de décryptage de conteneurs de liens (DLC, CCF…) : uniquement des liens HTTP/HTTPS directs.
- L'analyse de pages ne lit que le HTML reçu : les pages dont le contenu est généré par JavaScript
  (applications monopages, lecteurs vidéo chargés dynamiquement) ne peuvent pas être analysées sans WebView ;
  les liens de streaming `.m3u8` / `.mpd` sont ignorés et un `og:video` pointant vers un lecteur intégré n'est pas retenu.
- Extraction automatique : **ZIP uniquement** (pas de RAR, 7z, archives chiffrées ou multi-volumes).
- Le téléchargement segmenté dépend du support de `Range` par le serveur (sinon : flux unique, sans reprise).
- Authentification HTTP, cookies et proxies ne sont pas gérés (hors en-têtes fournis par un module).
- SoundCloud : les liens de fichier original renvoyés par l'API sont signés et expirent ; un téléchargement
  repris très longtemps après peut échouer (le relancer depuis le LinkGrabber). Le module dépend de l'API
  non documentée du site web, qui peut changer.
- La limite de vitesse est globale (partagée entre tous les téléchargements).
- Médias : l'extraction dépend de yt-dlp et des sites, qui changent souvent (mettre yt-dlp à jour en cas d'erreur) ; les contenus
  protégés par DRM, privés ou réservés aux abonnés (sans cookies, non gérés) ne fonctionnent pas ; les playlists sont limitées à
  200 entrées ; la barre de progression d'un téléchargement vidéo+audio ne recule jamais mais est approximative (deux flux) ;
  l'APK est nettement plus gros qu'avant (voir « APK par ABI »).
- Le build de debug est signé avec la clé de debug ; aucune configuration de release / signature n'est fournie.
- Le projet a été compilé et testé unitairement, mais le comportement sur appareil réel n'a pas été
  validé automatiquement dans cet environnement (pas d'émulateur).

## Licence

LinkGrabber est distribué sous **GNU GPL v3** (voir [`LICENSE`](LICENSE)) : il embarque youtubedl-android (GPL-3.0), et
l'application dans son ensemble doit donc être distribuée sous une licence compatible. Composants tiers (aussi listés dans
*Réglages → Licences open source*) :

| Composant | Licence |
|---|---|
| yt-dlp | Unlicense (domaine public) |
| youtubedl-android (library, ffmpeg, aria2c) | GPL-3.0 |
| FFmpeg (build fourni par youtubedl-android) | LGPL-2.1+ / GPL-2.0+ selon la configuration de compilation |
| aria2 | GPL-2.0-or-later |
| Python embarqué, QuickJS | PSF, MIT |
| Jsoup | MIT |
| OkHttp, Coil, Jackson, AndroidX / Compose / Room, coroutines Kotlin | Apache-2.0 |

Le projet n'est affilié ni à Seal, ni à yt-dlp, ni à JDownloader ; le code d'intégration a été écrit pour ce projet sans
reprendre de code de Seal. **Vous êtes responsable du respect des conditions d'utilisation des sites et du droit d'auteur.**
