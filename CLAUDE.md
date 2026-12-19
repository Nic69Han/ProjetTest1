# Grappin — consignes pour les agents

Lis ce fichier en entier avant de travailler sur le projet. Il fait foi sur la vision produit, les règles et la façon de travailler. En cas de doute, demande à NiChaN (le propriétaire) plutôt que d'improviser.

## 1. Le projet

- **Grappin** : app Android (Kotlin, Jetpack Compose M3, Room, Media3, WorkManager, Glance, yt-dlp via youtubedl-android). Package `app.grappin`, minSdk 30, targetSdk 35.
- **Code source (privé)** : `Nic69Han/ProjetTest1`, dossier `Grappin/`, branche de travail **`Grappin-Source-Code`**. Le code source n'est pas publié ; il est fourni à la demande (licences GPL des composants).
- **Dépôt public** : `Nic69Han/Grappin` — uniquement la page de présentation (README en anglais, logo, captures, `assets/demo.webp`, `assets/social-preview.png`) et les releases (APK signé + `.sha256`). Jamais de code.
- **Maquettes** : canevas de design https://claude.ai/artifact/UoQCpAH5jWPPt9qgC61nj6. La rangée **« PROPOSITION FINALE »** (écrans `Fin01`…`Fin11`) et la rangée **« les moments waouh »** (`Wow1`…`Wow6`) sont la référence. Les autres rangées sont des pistes explorées.

### Commandes (depuis `Grappin/`)

```
./gradlew :app:testDebugUnitTest      # tests unitaires (doivent tous passer)
./gradlew :app:assembleDebug          # APK debug (arm64 : app/build/outputs/apk/debug/app-arm64-v8a-debug.apk)
./gradlew :app:minifyReleaseWithR8    # vérifie R8 sans keystore (règles dans app/proguard-rules.pro)
./gradlew :app:recordPaparazziDebug --tests 'app.grappin.screenshots.<Shots>'   # captures d'écran JVM, à regarder
./gradlew -q printVersion             # version calculée depuis version.properties
```

## 2. Façon de travailler (obligatoire)

1. **Sonnet code**, **Opus relit** (corrige seulement les vrais bugs), **l'agent principal audite** (relance les tests, regarde les captures, vérifie les règles ci-dessous) **avant** tout commit.
2. Maquette d'abord pour toute nouvelle interface ; le propriétaire valide avant le code.
3. Une bêta à la fois ; on ne livre jamais plusieurs gros chantiers non relus ensemble.
4. Ne jamais committer du travail en cours, ni des fichiers lourds (APK, `.whl`, rendus vidéo).
5. Réponds au propriétaire **en français**, de façon claire et concise.

### Commits

- **Aucune** ligne `Co-Authored-By`, **aucun** lien de session, **aucune** mention de Claude / Anthropic / IA — ni dans les commits, ni dans le code, ni dans les commentaires, ni dans les textes de l'app.
- Dépôt source : message court et descriptif en anglais.
- Dépôt public `Nic69Han/Grappin` : auteur **NiChaN** (`65731188+Nic69Han@users.noreply.github.com`), message `[NiChaN] <action courte>` (ex. `[NiChaN] Update screenshots`). Ne jamais réécrire son historique.

### Publier une bêta

1. Mettre `version=X.Y.Z-beta.N` dans `Grappin/version.properties` (SemVer ; le versionCode en découle).
2. Écrire `Grappin/release-notes/X.Y.Z-beta.N.md` (anglais, court, vendeur, sans jargon, aucune mention légale/IA/autre logiciel).
3. Committer et pousser **avant** le tag.
4. Le propriétaire crée la pré-version sur GitHub (tag `vX.Y.Z-beta.N`, cible `Grappin-Source-Code`, « Set as a pre-release »). Les agents ne peuvent pas pousser de tag.
5. Le workflow `grappin-release.yml` construit, signe, vérifie et publie sur `Nic69Han/Grappin`. Surveiller le run et vérifier que l'APK et le `.sha256` sont téléchargeables.

## 3. Vision produit

Grappin a **deux forces**, et chaque choix doit servir l'une ou l'autre :

1. **Télécharger n'importe quoi** (vidéo, musique, images, documents, livres, archives, FTP/SFTP, torrents…) et **tout ouvrir facilement**.
2. **Être un super lecteur de médias** : on doit avoir envie de **rester** dans Grappin pour écouter, regarder et lire.

Grappin est **hors Play Store** : personne ne le trouve par hasard. Il faut du **« waouh »** visible dans les 10 premières secondes, facile à montrer et à partager, pour donner envie aux gens de venir le télécharger. Toujours **léger, jamais fouillis**.

### Principes d'interface

- **Thème Grappin partout** : fond noir `#000`, surfaces `#14161E`, texte `#F2F3F7`, secondaire `#9AA0B4`, accent ambre `#FFB547`, police Figtree. On s'inspire de l'organisation de Spotify, Deezer, Apple Music, SoundCloud, Netflix — **pas** de leur style.
- **Peu de texte, mais pas zéro** : des symboles + des libellés courts. Chaque symbole a une description d'accessibilité.
- **Navigation** : barre du bas **⬇ Téléchargements · ＋ (ajouter un lien, au centre, ambre) · Bibliothèque** ; **⌕ Rechercher** et **⚙ Réglages** en ronds en haut à droite.
- **Accueil** : grande affiche « Reprendre », musique en cours avec son onde, Flow, Souvenirs, accès aux types, « Ajoutés récemment ».
- **Bibliothèque** : 8 tuiles — Musique, Vidéos, Photos, Podcasts, **Livres**, Documents, Archives, Autres — puis les récents.
- **Livres ≠ Documents** : Livres = EPUB, CBZ/CBR, FB2, et les PDF que l'utilisateur range dans Livres. Un PDF est un Document par défaut ; l'utilisateur peut le passer en Livre (et inversement, choix mémorisé) ; Grappin le suggère pour un PDF long avec table des matières. MOBI/AZW3 : rangés dans Livres mais ouverts avec une autre app.
- **Lire en écoutant** : ouvrir un livre ne coupe jamais la musique ; mini-lecteur aux couleurs du thème de lecture ; la lecture à voix haute met la musique en pause puis la reprend.

## 4. Feuille de route (dans cet ordre)

| Bêta | Contenu |
|---|---|
| 4 | Mise à jour in-app (autorisation « sources inconnues » demandée avant le téléchargement) ; versions DRM écartées (prêt). |
| 5 | Publiée. Versions protégées affichées avec badge ; lecteur EPUB ; lire pendant le téléchargement ; streaming + local mélangés ; vidéo → audio écran éteint ; nouvel accueil ; NewPipeExtractor ; « Reprendre la lecture » ; « Ouvrir avec Grappin » (audio/vidéo). |
| 6 | Correctif rapide : `Download/Grappin` rangé par type puis par groupe (dossiers en anglais : `Music/<Artiste>/<Album>` ou `Music/<Playlist>`, `Videos/<Chaîne>`, `Podcasts/<Émission>`, `Books`, `Documents`, `Archives`, `Images/<Galerie>`, `Other`) avec déplacement unique des fichiers existants ; retrouver livres/documents après réinstallation en un appui (sélecteur Android sur `Download/Grappin`) ; APK de test installés à côté (« Grappin test »). |
| 7 | **Scan de tout le téléphone** (voir ci-dessous) ; paroles synchronisées (LRCLIB) ; **Moments** ; **liens entre médias** ; invitation à partager (QR) ; section **« Découvrir »** sur l'accueil : **Classements** (Deezer, Apple Music, Spotify, Shazam — métadonnées publiques, son via YouTube/SoundCloud), **Radio** en direct (Radio Browser), **Livres gratuits** (Project Gutenberg, Standard Ebooks). Maquettes : rangée « bêta 7 » du canevas. |
| 8 | **Explorer** dans la recherche ⌕ (YouTube, SoundCloud, Bandcamp, podcasts, radios, livres) ; **recherche dans ce qui est dit** (transcription sur le téléphone, module optionnel) ; lecteur vidéo complet (gestes, chapitres, passer l'intro auto, sous-titres réglables, Cast, PiP). |
| Ensuite | MusicBrainz + Cover Art Archive ; **moteurs** (aria2, gallery-dl, streamlink) ; photos et documents complets. Android Auto / Google Maps : abandonné pour l'instant. |

### Détail des fonctions « waouh »

- **Lire pendant le téléchargement** : un lien collé joue en ~2 s ; barre à deux niveaux (lu / déjà téléchargé) ; on peut avancer jusqu'à la partie téléchargée.
- **Streaming + local** : une même liste mélange ✓ (sur le téléphone, hors ligne) et ☁ (lu en streaming depuis sa source, façon NewPipe) ; « Tout lire », « Tout garder », « ↓ Garder » dans le mini-lecteur ; ce qui est rejoué est gardé automatiquement ; streaming en Wi-Fi seulement par défaut ; cache temporaire limité, qui respecte la limite d'espace.
- **Vidéo → audio écran éteint** : la vidéo continue en son seul (écran verrouillé), puis reprend en vidéo au même moment.
- **Recherche dans ce qui est dit** : une recherche couvre transcriptions de podcasts/vidéos, sous-titres, livres et paroles ; ouvre au bon moment ; tout est fait **sur le téléphone**, rien n'est envoyé.
- **Liens entre médias** : « Aussi dans ta bibliothèque » (titres d'un live, clip, interview, film d'un livre…).
- **Moments** : film automatique partageable, signé discrètement « Fait avec Grappin » + lien.

### Scan de tout le téléphone (bêta 7)

- La bibliothèque peut inclure les médias de tout le téléphone, pas seulement `Download/Grappin`, via MediaStore.
- Filtres par défaut : musique = fichiers « musique »/« podcast » **≥ 60 s et ≥ 500 Ko**, sans sonneries/notifications/alarmes/notes vocales (WhatsApp, Telegram, « Recordings ») ; vidéos **≥ 10 s** (enregistrements d'écran en option) ; photos **≥ 50 Ko et ≥ 400 px**, sans miniatures/stickers/`Android/data` (captures d'écran en option).
- Réglages › Bibliothèque › « Sources » : activation par type (musique et vidéos activées, **photos désactivées** par défaut), seuils réglables, dossiers inclus/exclus.
- Marque d'origine « Grappin » / « Téléphone » et filtre correspondant. Index local uniquement, rien ne quitte le téléphone. Maquette de la page « Sources » avant le code.

### Pochette, paroles, sous-titres

- Pochette **toujours** intégrée au fichier : Cover Art Archive → pochette de la source (Deezer/Spotify…) → recherche iTunes → pochette générée (titre + artiste). Jamais de fichier sans image.
- Paroles : LRCLIB (synchronisées si possible), intégrées au fichier + `.lrc` ; affichage synchronisé dans le lecteur ; si absentes, le dire.
- Sous-titres vidéo : récupérés et intégrés quand la plateforme en fournit (langue choisie, FR/EN en secours).

### Moteurs (décisions)

- **NewPipeExtractor** : recherche rapide (Spotify/Deezer/Shazam/Boomplay) + secours YouTube.
- **aria2** : multi-connexions ; **torrents et liens magnet actifs d'office**, « continuer à partager après » **désactivé** par défaut, Wi-Fi seulement par défaut, avec une phrase honnête sur le partage pendant le téléchargement.
- **gallery-dl** : images et galeries (vérifier d'abord la faisabilité sur le Python embarqué).
- **streamlink** : essai de faisabilité d'abord ; sinon améliorer les directs avec yt-dlp.

## 5. Règles non négociables

- **Jamais de contournement de DRM** (pas de `--allow-unplayable-formats`, pas de déchiffrement, pas de clés). Les versions protégées sont **affichées** avec un badge « Protégée » mais ne sont jamais choisies automatiquement ni téléchargeables. Même règle pour les livres (Adobe/LCP/Kindle) : message clair.
- **Spotify, Deezer, Shazam, Boomplay** : uniquement les **métadonnées publiques** (API publique Deezer, page publique Spotify embed, JSON-LD). Jamais d'audio venant de ces services, jamais de compte ni de jeton, jamais l'API Spotify. L'audio vient des sources déjà prises en charge (yt-dlp, NewPipe).
- **Vie privée** : pas de compte, pas de pub ; statistiques anonymes facultatives (Aptabase), opt-in, jamais de liens/noms de fichiers/titres ; les traitements (transcription, analyse) se font sur le téléphone. Rien n'est envoyé sans l'accord explicite de l'utilisateur ; la clé Aptabase n'est jamais dans le code (secret `GRAPPIN_APTABASE_KEY`) ; tout nouvel événement passe par la liste blanche de `app.grappin.analytics.AnalyticsEvents`.
- **Licences** : toute nouvelle bibliothèque est ajoutée à la page Licences de l'app ; respecter les obligations GPL (source à la demande).
- **Qualité** : chaînes dans toutes les langues de l'app (`values`, `-fr`, `-es`, `-pt`, `-pt-rBR`, `-zh-rCN`) ; accessibilité (descriptions de contenu) ; aucun travail sur le thread principal ; migrations Room testées et ajoutées à `ALL_MIGRATIONS` ; règles R8 vérifiées avec `minifyReleaseWithR8`.
