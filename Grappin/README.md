# Grappin (Android)

Gestionnaire de téléchargements pour Android, **inspiré des fonctionnalités de JDownloader**
(capture de liens, paquets, file de téléchargement, reprise, segmentation). Application
originale : elle n'utilise ni le nom, ni le logo, ni les ressources de JDownloader et n'a aucun lien
avec ce projet.

- Package : `app.grappin` — Kotlin, Jetpack Compose (Material 3), Room, OkHttp, coroutines/Flow
- `minSdk 30` (Android 11), `targetSdk`/`compileSdk 35`

## Fonctionnalités

- **Onglet Liens** : collez une ou plusieurs URL (ou un texte contenant des URL, extraites par regex),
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
- **Stockage** : les fichiers terminés sont copiés dans `Téléchargements/Grappin/<paquet>/` via
  MediaStore.
  Boutons **Ouvrir** et **Partager** sur les fichiers terminés (URI `content://` / FileProvider).
- **Réglages** : organisés comme ceux d'iOS (voir « Réglages » ci-dessous).
- Interface en **6 langues** : anglais (par défaut), français, espagnol, portugais (Brésil), portugais (Portugal) et chinois simplifié ; voir « Langues » ci-dessous.

## Lecteur intégré

Les fichiers audio et vidéo terminés se lisent dans l'application, comme dans un lecteur de musique ou de vidéo.

- **Depuis Téléchargements** : un bouton **Lire** remplace *Partager* sur les lignes audio/vidéo terminées (Partager et *Ouvrir avec…*
  restent dans le menu « ⋮ ») ; toucher la ligne lit aussi. La **file** est formée des médias terminés du même paquet, dans l'ordre
  du paquet (position manuelle, puis identifiant) ; si le paquet ne contient rien d'autre, tous les médias terminés sont mis en file,
  pour que Suivant / Précédent fonctionnent toujours. Un fichier déplacé ou supprimé donne un message clair (et la lecture saute au suivant).
- **Lecture en arrière-plan** : Media3 (ExoPlayer + MediaSession, `androidx.media3` 1.5.1) dans `PlaybackService`
  (`MediaSessionService`, service de premier plan `mediaPlayback`) : notification média standard, commandes de l'écran verrouillé et du
  Bluetooth (lecture, pause, suivant, précédent, avance/retour de 10 s, position).
- **Mini‑lecteur** au‑dessus de la barre de navigation flottante (même verre dépoli) : pochette (celle intégrée au fichier, sinon la
  miniature), titre, lecture/pause, suivant, fine barre de progression ; toucher ouvre le lecteur complet.
- **Lecteur complet** : grande pochette (audio) ou surface vidéo (ratio respecté, toucher pour afficher les commandes, bouton plein
  écran en paysage), titre et auteur, barre de position avec temps écoulé/restant (chiffres tabulaires), précédent / lecture‑pause /
  suivant, ±10 s, vitesse (0,5×–2×), répétition (aucune / tout / un titre), lecture aléatoire, **minuteur d'arrêt** (15 / 30 / 60 min ou
  fin du titre). Glisser vers le bas réduit en mini‑lecteur. Retour haptique sur lecture/pause.
- Code dans `player/` (`PlayQueue` : file ; `PlayerLogic` : formats de temps, vitesses, minuteur ; `PlayerController` ; `PlaybackService`)
  et `ui/PlayerUi.kt`. La logique pure (file, formats, minuteur) est testée unitairement (`PlayerLogicTest`).

## Lecteur EPUB intégré

Un fichier `.epub` terminé s'ouvre dans l'application (activité `ReaderActivity`, tâche à part : la musique et la vidéo en
picture-in-picture de l'activité principale ne sont jamais interrompues ; aucun focus audio n'est demandé). Les EPUB venant d'autres
applications (`ACTION_VIEW`, `application/epub+zip` ou nom en `.epub`) s'ouvrent aussi dans le lecteur.

- Moteur : **Readium Kotlin toolkit 3.0.3** (`readium-shared`, `-streamer`, `-navigator`, licence BSD-3-Clause), la dernière version
  qui compile avec Kotlin 2.0 / compileSdk 35 / Media3 1.5 (3.2+ demande Kotlin 2.3+, 3.4 Kotlin 2.4 et compileSdk 36+).
- Page : fond « papier » et texte serif par défaut ; barre du haut (retour, titre · chapitre, marque-page, « Aa », recherche) qui se
  masque d'un toucher ; barre de progression en bas (« 34 % », temps restant dans le livre ou le chapitre, estimé d'après les
  positions Readium) ; toucher les bords gauche / droit ou glisser tourne les pages.
- Réglages du texte : taille, police (Originale / Serif / Sans / adaptée à la dyslexie, OpenDyslexic fournie par Readium), thème
  (Papier / Clair / Sépia / Nuit = noir pur pour OLED), interligne, marges, pages ou défilement, touches de volume (désactivé par défaut).
- Sommaire, marque-pages, recherche dans le livre, reprise à la position exacte (Locator Readium en JSON, table Room `book_state`,
  base en version 13, migration 12 → 13). Rayon **Livres** / **Documents** (`shelf` + `userOverride`) : EPUB = Livres par défaut.
- Mini-lecteur dans le lecteur quand quelque chose est en lecture (le même lecteur que l'application, thème de lecture respecté).
- Un livre protégé (Adobe ADEPT, LCP) est reconnu et refusé avec un message clair ; rien n'est contourné.
- Pas encore : lecture à voix haute (TTS), surlignage des résultats de recherche, PDF dans le lecteur (l'adaptateur pdfium de Readium existe).

## Onglet Player (« Lecteur »)

L'onglet **Player** (premier de la barre : Player · Liens · Téléchargements · Réglages ; libellé traduit : « Lecteur » en français et en portugais du Portugal, « 播放器 » en chinois, « Player » ailleurs) réunit
tout ce qui se lit :

- **En cours de lecture** (pochette, titre, progression, lecture/pause ; toucher ouvre le lecteur complet) ou, au repos, une carte
  **Reprendre** pour le dernier élément lu (« Reprendre à 12:30 » / « Depuis le début »).
- **Bibliothèque** : tous les audios/vidéos terminés (base de données **et** fichiers encore présents dans Downloads/Grappin, trouvés via
  MediaStore). Filtre Tout / Vidéos / Musique, recherche (sans accents ni casse), tri (date
  d'ajout, titre, durée, paquet), **regroupement par paquet** (comme des albums : pochette, nombre d'éléments, durée). Les fichiers
  supprimés ou déplacés sont masqués. **Tout lire** / **Lecture aléatoire**.
- **Playlists** (Room, migration v5 → v6 sans perte) : créer, renommer, supprimer, ajouter depuis le menu « ⋮ » d'une ligne,
  réordonner par glisser-déposer, retirer par balayage, lire. Les éléments sont identifiés par l'emplacement du fichier : une playlist
  survit à « Effacer les terminés ».
- **File d'attente** (depuis le lecteur complet et le menu du mini-lecteur) : glisser pour réordonner, balayer pour retirer, « Lire
  ensuite » / « Ajouter à la file » depuis chaque ligne, « Vider la file ».
- Le **minuteur d'arrêt** est accessible depuis l'onglet.

**Lecture continue** (activée par défaut ; bouton dans le lecteur complet et réglage) : lancer un élément de la bibliothèque construit la
file avec **toute la bibliothèque** à partir de cet élément (filtre, tri et regroupement respectés) ; quand la file se termine (et que la
répétition est désactivée), la suite de la bibliothèque est ajoutée automatiquement (dans l'ordre courant, ou aléatoire si la lecture
aléatoire est active), en sautant les fichiers indisponibles. Aléatoire et répétition (aucune / tout / un) sont mémorisés ; la lecture
aléatoire est celle de l'app (elle réordonne la suite de la file), pas celle d'ExoPlayer.

**Reprise** : la position est enregistrée (toutes les 5 s, en pause, au changement de titre) ; elle est reprise si > 5 s et < 95 %.

**Vidéo** : double appui gauche/droite = −/+ N s (5/10/15/30, avec indicateur), glissement vertical moitié gauche = luminosité (attribut
de la fenêtre, rien n'est modifié dans le système), moitié droite = volume (musique), pincer = remplir/ajuster, valeurs affichées en
bulle. **Picture-in-picture** (`supportsPictureInPicture`, entrée automatique à Android 12+, actions précédent/lecture-pause/suivant,
interface masquée en PiP). Réglage « Garder le son en arrière-plan » : désactivé, la vidéo se met en pause quand l'app passe en arrière-plan
(hors PiP). **Pistes** : sous-titres (intégrés ou fichiers `.srt`/`.vtt` à côté de la vidéo, nom `<vidéo>[.<langue>].srt`) et piste audio
quand il y en a plusieurs. **Égaliseur** intégré au pipeline audio du lecteur
(`EqAudioProcessor`, 5 filtres en cloche à 60 Hz, 230 Hz, 910 Hz, 3,6 kHz et 14 kHz, ±12 dB, avec pré-atténuation anti-saturation) :
préréglages Neutre / Basses / Voix / Aigus, curseurs par bande, mémorisé. Il ne passe pas par `android.media.audiofx.Equalizer`,
qui coupait le son sur certains téléphones (conflit avec les effets audio du système).

**Plein écran** : « Quitter le plein écran » et Retour restaurent l'orientation automatique (`UNSPECIFIED`) et les barres système ;
tourner l'appareil en portrait quitte aussi le plein écran ; fermer le lecteur restaure aussi. Si la rotation automatique du système est
verrouillée, le portrait est d'abord forcé puis rendu au système.

**Réglages › Lecteur** (« Player » en anglais) : lecture continue, garder le son en arrière-plan, reprise, vitesse par défaut, égaliseur, PiP, durée du double
appui ; indexés dans la recherche des réglages. Ces préférences sont dans un fichier à part (`player`) et ne font pas partie de la
sauvegarde JSON.

Code : `player/` (`Library`, `ContinuousPlayback`, `ResumeRules`, `ListOps` = playlists et file, `PlayerExtras` = égaliseur, gestes,
sous-titres, `PlayerPrefs`, `MediaScanner`, `AudioFx`), `ui/PlayerTab.kt`, `ui/QueueUi.kt`, `ui/VideoGestureLayer.kt`,
`ui/EqualizerUi.kt`, `ui/settings/PlayerPage.kt`. Logique pure testée : `LibraryLogicTest`, `PlayerExtrasTest`, `FullscreenOrientationTest`,
migration `MigrationV6SqlTest`.

## Réglages

L'onglet Réglages est une hiérarchie : une page d'accueil (grand titre, version, **recherche**, carte Grappin, groupes de lignes
avec un résumé en direct) et une sous-page par ligne. Code dans `ui/settings/` (accueil, composants, pages), logique pure testée
unitairement dans `SettingsSummaries` (résumés des lignes), `SettingsSearch` (index de recherche, sans accents ni casse, mots-clés dans chaque langue + anglais)
et `SettingsReset`.

- **Recherche** : filtre un index statique de tous les réglages ; toucher un résultat ouvre la sous-page, fait défiler jusqu'au réglage
  (en ouvrant « Avancé » si besoin) et le met brièvement en surbrillance.
- **Carte Grappin** → *Prise en charge des sites* (version du moteur média en grand, **canal de mise à jour Stable / Nightly**, *Mettre à jour*, mise à jour automatique, état : prête / initialisation / échec).
- **Général** : Langue, Apparence. **Téléchargements** : Téléchargements (simultanés en pas à pas, limite de vitesse via une feuille de choix
  Illimitée / 512 Ko/s / 1 / 2 / 5 / 10 Mo/s / Personnalisée, Wi‑Fi uniquement, démarrage automatique, « si le fichier existe déjà »,
  *Avancé* : segments par fichier), Planificateur (sélecteurs d'heure natifs, jours, limite), Archives. **Liens** : Analyse des pages
  (*Avancé* : profondeur d'exploration), Filtres, Règles automatiques, Modules par site, Comptes (cookies des sites connectés). **Médias** : Format par défaut (*Avancé* :
  téléchargement multi-connexion), Sous-titres et SponsorBlock. **Données** : Statistiques, Sauvegarde (date de la dernière exportation
  mémorisée). **À propos** : licences, mentions, licence de l'extraction RAR.
- Chaque description tient sur une ligne ; les explications longues sont derrière un bouton ⓘ (feuille). Les sections *Avancé* sont repliées
  par défaut. Chaque page qui a des valeurs réinitialisables se termine par « Réinitialiser cette section » (confirmation dans l'application ;
  seuls les réglages de la page reviennent aux valeurs par défaut).
- Retour : bouton « ‹ Réglages » en haut ou retour système ; toucher à nouveau l'onglet Réglages revient à l'accueil. Les filtres, règles et
  statistiques restent des pages plein écran.

## Langues

Langues livrées : anglais (`values/`, par défaut), français (`values-fr`), espagnol neutre Espagne + Amérique latine (`values-es`),
portugais du Brésil (`values-pt-rBR`), portugais du Portugal (`values-pt`) et chinois simplifié (`values-zh-rCN`).

- **Sélecteur** : Réglages › Général › **Langue** : « Langue du système » (⚙️) puis 🇫🇷 Français, 🇬🇧 English, 🇪🇸 Español,
  🇧🇷 Português (Brasil), 🇵🇹 Português (Portugal), 🇨🇳 中文（简体）, chacune écrite dans sa propre langue, avec une coche sur le choix
  actif ; la ligne d'accueil affiche le choix courant avec son drapeau. La page est dans l'index de recherche (mots-clés dans chaque langue).
- **Mécanisme** : langues par application (`AppCompatDelegate.setApplicationLocales`, AppCompat 1.7 ; `MainActivity` hérite donc d'`AppCompatActivity`,
  thème parent `Theme.AppCompat.*`). Android 13+ : `LocaleManager` via AppCompat, appliqué aussi aux services et notifications, et la langue
  apparaît dans les réglages système « Langues des applications » (`res/xml/locales_config.xml`). Android 11–12 : AppCompat la mémorise
  (`AppLocalesMetadataHolderService`) et l'application aux activités ; l'`Application` et les services (notifications) l'appliquent via
  `AppLocale.wrap`. Le changement est immédiat (l'activité est recréée) et persiste.
- **Chinois** : Figtree n'a pas de glyphes CJK ; Android bascule sur la police système pour les caractères manquants.
- **Ajouter une langue** : créer `values-xx/strings.xml` (mêmes clés que l'anglais, pluriels adaptés à la langue), ajouter la langue à `AppLanguage`
  et à `locales_config.xml` ; `SettingsResourcesTest` vérifie clés, marqueurs (`%1$s`, `%d`…), quantités de pluriels, apostrophes échappées,
  absence de « yt-dlp » et la cohérence de `locales_config.xml`.
- **Important** : les traductions (espagnol, portugais, chinois) ont été **rédigées par une IA** et n'ont **pas été relues par
  des locuteurs natifs** : à faire relire avant toute publication. Non vérifié sur appareil : rendu des drapeaux (emoji), repli CJK, recréation de l'activité.

## Nouveau look

Interface reprise de maquettes « à la Apple » (sans aucune ressource Apple), entièrement en Compose :

- **Palette** : bleu marine `#1D2B6B`, ambre `#FFB547` (texte sur ambre `#3A2600` / `#1A1305`), encre `#0E1220`. Clair : fond
  `#F2F3F7`, cartes blanches ; sombre : noir pur `#000000`, cartes `#14161E`, surface secondaire `#262A38`. Succès `#46C77A`,
  erreur `#E5484D`. Suit le mode sombre du système, avec un choix **Système / Clair / Sombre** dans les Réglages
  (les couleurs dynamiques Material You ne sont plus utilisées : la palette de la marque est fixe).
- **Police Figtree** (SIL OFL 1.1, `res/font/figtree.ttf`, police variable 400–800 ; notice et licence complète dans
  *Réglages → À propos → Licences open source*), chiffres tabulaires (`tnum`) pour les vitesses, tailles et durées.
- **Grand titre** par onglet (34 sp, graisse 800) avec petit sous-titre grisé (« 24 fichiers trouvés · 2 paquets »,
  « 3 en cours · 12,4 Mo/s ») qui se réduit dans la barre du haut au défilement.
- **Barre de navigation flottante** (coins 32 dp) en verre dépoli grâce à [Haze](https://github.com/chrisbanes/haze) 1.1.1 :
  le contenu est flouté derrière la barre sur Android 12+, simple teinte translucide en dessous ; l'onglet actif a une pastille.
- **Onglet Liens** : bannière ambre « Lien dans le presse-papiers » avec bouton *Ajouter* (le presse-papiers n'est lu que lorsque
  l'application est au premier plan et a le focus), paquets en cartes (rayon 22 dp, ombre très douce en clair, aucune en sombre)
  avec filtres de catégorie en pastilles et cases rondes, médias en carte sombre avec miniature et pastille de format,
  grand bouton ambre flottant « Télécharger N fichiers ».
- **Feuille « Ajouter des liens »** (`ModalBottomSheet`, 32 dp) : champ multiligne à chasse fixe, pastilles « 3 liens détectés » /
  « 2 vidéos ou musiques », interrupteur *Analyser les pages*, contrôle segmenté Vidéo / Audio MP3 / Personnalisé et bouton
  « Analyser N liens ».
- **Onglet Téléchargements** : trois tuiles (Vitesse, Restant, Fin vers), **anneaux de progression** de 52 dp avec le pourcentage,
  lignes à **glisser pour révéler** *Reprendre/Pause* et *Supprimer* (les mêmes actions existent dans le menu « ⋮ » de chaque ligne et
  comme actions d'accessibilité), section *Terminé* avec bouton Partager, couleurs de succès/erreur.
- **Mouvement** : animations à ressort pour les changements de liste (`animateItem`), nombres qui glissent vers leur nouvelle valeur,
  retours haptiques légers à l'ajout, au démarrage, à la pause et à la fin d'un téléchargement. Descriptions de contenu sur tous les
  boutons-icônes, zones tactiles de 48 dp.

## Fonctions « à la JDownloader »

- **Archives** : après téléchargement, extraction automatique de **ZIP** (zip4j), **7z** (Apache Commons Compress + XZ) et **RAR**
  (Junrar). Junrar lit RAR 1.x à 4.x ; **RAR5 n'est pas pris en charge** : l'archive est détectée (signature) et la ligne affiche
  « Les archives RAR5 ne sont pas encore prises en charge » au lieu d'échouer en silence. **Archives en plusieurs parties** :
  `.part1.rar`/`.part2.rar…`, `.rar` + `.r00`/`.r01…`, `.7z.001…`, `.zip.001…` ; l'extraction ne démarre que lorsque **toutes**
  les parties du lot sont terminées (numérotation sans trou), à partir de la première partie (`ArchiveSets`, testé). **Mots de passe** :
  liste dans les Réglages (un par ligne) + mot de passe facultatif par paquet ; ordre d'essai = mot de passe du paquet, puis la liste ;
  message clair « Mot de passe requis » / « Mot de passe incorrect ». Option *Supprimer l'archive après extraction réussie*
  (désactivée par défaut). Protection « zip slip » pour tous les formats (`ZipPaths.safeEntryPath`). Les fichiers extraits vont dans
  `Téléchargements/Grappin/<paquet>/<nom de l'archive>/`.
- **Si le fichier existe déjà** : *Demander* / *Renommer automatiquement* (`nom (1).ext`, par défaut) / *Écraser* / *Ignorer*,
  pour les téléchargements normaux et médias enregistrés dans Téléchargements. « Demander » affiche une boîte de dialogue ; si
  l'application est en arrière-plan, le fichier est renommé et une note est ajoutée sur la ligne. Grappin ne peut
  remplacer que les fichiers qu'il a créés lui-même ; sinon le nouveau fichier est renommé (avec une note).
- **Priorités et ordre de la file** : priorité par paquet et par fichier (la plus haute, haute, normale, basse) et ordre manuel :
  **glisser-déposer** (appui long) pour réordonner les paquets et les fichiers de la section *En cours*, ou *Placer en premier /
  en dernier* dans le menu « ⋮ » (accessibilité). Le moteur choisit le prochain élément par priorité effective (la plus urgente de
  celle du paquet et du fichier), puis ordre du paquet, puis ordre du fichier (`QueueOrder`, testé). Room v3 → v4 : colonnes
  `priority`, `position`, `checksum`, `integrity`, `completedAt` et table `packages`, sans perte de données (instructions SQL
  testées sur une base v3 remplie, avec JDBC SQLite).
- **Réglages par paquet** (menu du paquet → *Réglages du paquet*) : sous-dossier de destination (par défaut le nom du paquet, donc
  `Téléchargements/Grappin/<paquet>/`), mot de passe des archives, commentaire.
- **Contrôle d'intégrité** : si la page ou l'utilisateur fournit une empreinte, elle est vérifiée après téléchargement. Sources :
  champ *Somme de contrôle…* dans le menu « ⋮ » d'un fichier (MD5, SHA‑1, SHA‑256 ou CRC32, algorithme deviné d'après la longueur),
  en-têtes HTTP (`Content-MD5`, `Digest`, `X-Checksum-*`) et fichiers `.md5`, `.sha1`, `.sha256`, `.sfv` du même paquet (formats GNU,
  BSD, SFV, empreinte seule). Pastille **Vérifié** ou **Somme de contrôle incorrecte** (le fichier reste enregistré).
- **Démarrage automatique** : *Démarrer dès que les liens sont analysés* (désactivé par défaut).
- **Planificateur** (WorkManager) : heure de démarrage de tous les téléchargements et heure de pause, chacune facultative, avec
  jours de la semaine, et *limite de vitesse pendant cette période*. WorkManager est volontairement inexact : « peut démarrer avec
  quelques minutes de retard ».

## Moteur de recherche rapide (NewPipeExtractor)

[NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) v0.27.1 (GPL-3.0-or-later, JitPack, dépôt Gradle limité au groupe
`com.github.TeamNewPipe`) sert **uniquement** à deux choses, sans processus yt-dlp : la recherche « le trouver ailleurs » (YouTube, puis SoundCloud
en secours, mêmes candidats et même notation `TrackMatcher`) et l'adresse de lecture d'un lien YouTube / SoundCloud (audio m4a/opus au meilleur débit ;
vidéo progressive ≤ 720p ou HLS). Les téléchargements restent sur yt-dlp. Les versions protégées (Go+, payantes, réservées aux membres) sont signalées et
jamais lues. Au moindre échec (site modifié, limitation, aucun flux) ou quand l'adresse donnée est refusée par le lecteur, **yt-dlp prend le relais en
silence** ; après 3 échecs de suite le moteur est mis en pause 10 minutes. Code : `app.grappin.engine.newpipe`.

## Médias (yt-dlp)

Le téléchargement de médias s'appuie sur [yt-dlp](https://github.com/yt-dlp/yt-dlp) (domaine public, Unlicense) intégré via la
bibliothèque [youtubedl-android](https://github.com/yausername/youtubedl-android) (`io.github.junkfood02.youtubedl-android:library`,
`:ffmpeg`, `:aria2c`, version 0.18.1 ; Python, yt-dlp, FFmpeg et aria2c sont embarqués dans l'APK). Le code d'intégration de
Grappin est écrit pour ce projet.

- **Initialisation** : `YoutubeDL`, `FFmpeg` et `Aria2c` sont initialisés une seule fois, hors du thread principal, dans
  `GrappinApp` (`YtDlpManager`). Le premier démarrage décompresse Python/yt-dlp (quelques secondes) ; en cas d'échec,
  le message d'erreur est affiché (message + page *Prise en charge des sites* des Réglages) et les liens retombent sur le chemin générique.
- **Quand yt-dlp est utilisé** : liens `youtube.com` / `youtu.be` / `music.youtube.com` / `soundcloud.com` directement ;
  pour tout autre lien, **seulement si** le contrôle « fichier direct » aboutit à une page HTML et que le réglage
  *Utiliser yt-dlp pour les autres sites* est activé (par défaut). Si yt-dlp répond « Unsupported URL », l'analyse
  approfondie des pages habituelle prend le relais.
- **Métadonnées** : `yt-dlp --dump-single-json --flat-playlist` (titre, auteur, durée, miniature, formats, entrées de playlist,
  200 entrées au maximum), analysé par `YtDlpInfoParser`. Une playlist donne un paquet avec un élément par vidéo (infos « plates »,
  sans requête par élément).
- **Choix de format par élément** (menu dans l'onglet Liens, et « Format pour tous » pour un paquet) : meilleure vidéo+audio (mp4),
  plafonds 2160/1440/1080/720/480 (`-S res:N`), meilleur audio → mp3 ou m4a (`-x --audio-format`), audio original (opus, sans
  conversion), ou **format personnalisé** (`-f <expression>`, passé comme un seul argument, jamais via un shell).
- **Réglages → Médias** (*Format par défaut*, *Sous-titres et SponsorBlock*) : mode par défaut (vidéo/audio), format audio par défaut, résolution maximale, intégration des
  métadonnées et de la miniature, sous-titres (+ langues), SponsorBlock (retrait des segments sponsor/autopromo/interaction,
  **désactivé par défaut**), aria2c (expérimental, désactivé par défaut). Section **yt-dlp** : version embarquée, bouton
  *Mettre à jour yt-dlp* (canal stable) et option *Mise à jour automatique au démarrage (hebdomadaire)* (désactivée par défaut,
  respecte « Wi‑Fi uniquement »).
- **Moteur** : nouveau type de téléchargement `MEDIA` (Room v2 → v3, trois colonnes nullables `kind`, `ytdlpOptions`,
  `thumbnailUrl` ; aucune donnée supprimée). yt-dlp s'exécute via `YoutubeDL.execute()` dans `cacheDir/ytdlp-dl/<id>/`
  (`-o "%(title).200B [%(id)s].%(ext)s" --no-mtime`) ; progression, ETA et vitesse (lue dans la ligne de sortie) alimentent la
  ligne de la liste et la notification ; le nombre de téléchargements parallèles est respecté. **Pause** = arrêt du processus
  (`destroyProcessById`), **Reprendre** = nouvelle exécution avec `--continue` ; **Annuler/Supprimer** efface les fichiers partiels.
  À la fin, les fichiers sont copiés dans `Téléchargements/Grappin/<paquet>/`. La limite de vitesse globale est répartie entre
  les processus actifs (`--limit-rate`).

> **Responsabilité** : vous êtes seul responsable du respect des conditions d'utilisation des sites et du droit d'auteur.
> N'utilisez la fonction média que pour des contenus que vous avez le droit de télécharger (vos propres contenus, licences
> libres, domaine public, autorisation du titulaire). Les auteurs de Grappin déclinent toute responsabilité en cas d'usage illicite.

### Erreur « HTTP Error 403: Forbidden » (YouTube)

YouTube bloque de plus en plus les téléchargements (jetons anti‑robot). Grappin n'implémente **aucun** contournement ni génération de
jeton ; il fournit seulement des outils de diagnostic :

- **Canal de mise à jour** (*Réglages › Médias › Prise en charge des sites*) : *Stable* (par défaut) ou *Nightly* (correctifs plus
  tôt, parfois moins fiable). Utilisé par *Mettre à jour* et par la mise à jour automatique (`UpdateChannel.STABLE` / `NIGHTLY`).
- **Note sur la ligne en échec** : pour un échec 403, un court texte explique que le site a refusé le téléchargement, avec l'action
  *Mettre à jour maintenant*.
- **Copier le rapport de diagnostic** (menu « ⋮ » d'un média en échec) : copie dans le presse‑papiers la version de l'application, du
  moteur média et d'Android, l'**hôte** de l'URL (jamais l'URL complète), le format choisi et les 60 dernières lignes de sortie du moteur
  (gardées dans un petit fichier du cache, `cacheDir/diag/<id>.log`, supprimé avec le téléchargement). Les requêtes d'URL, cookies,
  en‑têtes d'autorisation et valeurs ressemblant à des jetons sont retirés (`Diagnostics`, testé unitairement).

### Comptes et cookies (Réglages › Liens › Comptes)

Pour accéder à **vos propres** contenus privés ou personnels (mixes personnels SoundCloud, titres likés, playlists privées, vidéos
réservées aux membres ou soumises à une limite d'âge), vous pouvez vous connecter à un site. Grappin ne garde que les **cookies**
de la session, jamais votre mot de passe.

- **Se connecter dans le navigateur intégré** (*Ajouter un compte* : SoundCloud ou *Autre site* avec une adresse) : un navigateur plein
  écran (JavaScript activé, cookies tiers désactivés, User‑Agent de Chrome mobile, aucun script injecté, adresse en lecture seule,
  boutons retour et fermer). Vous vous connectez normalement puis touchez *Terminé* : Grappin lit alors les cookies du site dans le
  `CookieManager` (SoundCloud : `soundcloud.com` et `api-v2.soundcloud.com` ; autre site : l'hôte saisi et son domaine parent), les
  enregistre, puis **efface** cookies et stockage du navigateur. Le gestionnaire de cookies d'Android ne fournit que *nom=valeur* :
  les attributs (domaine exact, chemin, expiration) ne sont pas disponibles ; ces cookies sont donc gardés comme cookies de session
  du domaine lu, jusqu'à la déconnexion.
- **Importer un cookies.txt** (format Netscape, celui des extensions de navigateur) : aperçu des sites trouvés, choix de ceux à garder,
  refus clair d'un fichier mal formé (JSON, page web, lignes invalides, trop gros, expiré). **YouTube / Google** : Google bloque la
  connexion dans une WebView d'application ; pour YouTube, l'import est la seule voie : sur un ordinateur, connectez‑vous à YouTube,
  exportez vos cookies avec une extension « cookies.txt », copiez le fichier sur l'appareil et importez‑le.
- **Utilisation** : le moteur média reçoit, pour une URL d'un site connu, un fichier cookies temporaire (`noBackupFilesDir/cookie-tmp`,
  seulement les cookies de ce site, `--cookies`) supprimé juste après l'exécution (et balayé au démarrage) ; les requêtes HTTP du moteur
  et du résolveur portent un en‑tête `Cookie` seulement pour les hôtes d'un site enregistré (règles RFC 6265 : domaine, chemin, `Secure`
  uniquement en https, redirections vérifiées saut par saut) ; le module SoundCloud utilise le cookie `oauth_token` quand le jeton
  manuel est vide. Quand une recherche échoue en « introuvable » ou « connexion requise » sur SoundCloud ou YouTube sans compte, la note
  propose *Se connecter à …* puis *Réessayer* (pour YouTube : la page Comptes, à cause de l'import).
- **Déconnexion** : par site ou *Tout déconnecter* (supprime les cookies).
- **Modèle de sécurité** : les cookies donnent accès à votre compte. Ils sont chiffrés au repos (AES‑256‑GCM, clé dans l'Android
  Keystore, jamais exportée ; fichier `noBackupFilesDir/accounts/cookies.bin`), exclus de la sauvegarde Android (`allowBackup=false`,
  règles d'extraction) et de la sauvegarde JSON de Grappin, absents des rapports de diagnostic (tout `Cookie`/`Set-Cookie`, ligne de
  fichier cookies et chemin `--cookies` sont retirés), jamais écrits dans un journal, envoyés uniquement à leur propre site ; les
  cookies expirés sont supprimés au chargement. Si la clé du Keystore est perdue (restauration, nouvel appareil), le fichier est
  ignoré et supprimé : il faut se reconnecter. Limite : sur un appareil rooté ou avec un moteur média compromis, un fichier temporaire
  lisible quelques secondes ou la mémoire du processus restent exposés.

## FTP, FTPS et SFTP

Les liens `ftp://`, `ftps://` (TLS explicite, `AUTH TLS` ; implicite sur le port 990) et `sftp://` sont acceptés quand ils sont collés, partagés,
repris depuis le bandeau du presse‑papiers ou trouvés par l'analyse d'une page. Identifiants possibles dans le lien (`utilisateur:mot%40passe@hôte`,
décodés) ou depuis un **serveur enregistré** (*Réglages › Comptes › Serveurs (FTP / SFTP)* : hôte, port, protocole, identifiant, mot de passe ou
clé privée SSH importée par le sélecteur de fichiers + phrase secrète, dossier par défaut) ; sans identifiant, FTP se connecte en anonyme.

- **Onglet Liens** : taille, nom et état en ligne (`MLST` / `SIZE` / `LIST` pour FTP, `stat` pour SFTP). Un lien vers un **dossier** est listé (`MLSD`,
  sinon `LIST` Unix ou DOS) et devient un paquet à cocher ; avec *Inclure les sous‑dossiers* (Réglages › Téléchargements › FTP / SFTP), jusqu'à 5 niveaux
  et 2 000 fichiers, l'arborescence relative est conservée en sous‑dossiers de destination. Les liens symboliques non résolus sont ignorés.
- **Téléchargement** : même moteur que HTTP (limite de vitesse globale, Wi‑Fi uniquement, pause/reprise/annulation, reprises avec temporisation
  croissante, statistiques, doublons, sommes de contrôle, extraction d'archives, lecteur). Reprise par `REST` (FTP) ou décalage SFTP ; segments parallèles
  (1 à 4, 1 par défaut), chacun avec sa propre connexion si le serveur accepte `REST` ; nombre maximal de connexions par serveur (2 par défaut).
  Mode passif par défaut (actif en option), délai de connexion, encodage des noms (auto : UTF‑8 si le serveur l'annonce, ou toujours UTF‑8).
- **Clés d'hôte SFTP** : confiance à la première connexion. L'empreinte SHA‑256 est affichée dans une boîte de dialogue, puis mémorisée ; si elle change, la
  connexion est refusée avec un avertissement clair, et la clé ne peut être remplacée qu'après une confirmation explicite.
- **FTP en clair** : un avertissement unique rappelle que le mot de passe circule sans chiffrement (préférez FTPS ou SFTP).
- **Sécurité des identifiants** : les serveurs enregistrés (et les clés d'hôte approuvées) sont chiffrés comme les cookies (AES‑256‑GCM, clé Keystore, fichier
  `noBackupFilesDir/servers/servers.bin` distinct), exclus des sauvegardes Android, de la sauvegarde JSON et des rapports de diagnostic ; les mots de passe ne sont
  jamais journalisés et `utilisateur:mot@` est retiré des diagnostics, messages d'erreur, sauvegarde JSON et bandeau du presse‑papiers. Limite : les identifiants
  écrits directement dans un lien restent dans l'URL de la ligne de téléchargement (base Room privée de l'application, en clair).
- Bibliothèques : Apache Commons Net (FTP/FTPS) et sshj (SFTP) avec Bouncy Castle, toutes sous licence Apache‑2.0 / MIT (voir *À propos › Licences*) ; l'APK grossit
  d'environ 4 Mo (contenu compressé).

## Filtres, règles automatiques, statistiques et sauvegarde

### Filtres de liens (Réglages › Liens › Filtres)

Liste **ordonnée** de règles *Accepter* / *Ignorer*, chacune avec un nom, un interrupteur et des **conditions combinées par ET** :
hôte (contient / égal / regex), nom de fichier (liste d'extensions, contient, égal, regex), catégorie (vidéo, audio, image, archive,
document, autre), taille (min/max en Ko, Mo, Go), regex sur l'URL, source (lien collé / trouvé par l'analyse d'une page / entrée d'une
playlist média). **La première règle active qui correspond décide** ; aucune correspondance = le lien est conservé. Les filtres
s'appliquent quand un lien a fini d'être vérifié (sa taille et sa catégorie sont alors connues) : une condition de taille ne s'applique
jamais à un lien dont la taille est inconnue. Un lien ignoré n'est **pas supprimé** : il reste dans son paquet sous une ligne repliable
« N filtrés » qui le montre, indique quelle règle l'a ignoré et permet de le **restaurer** (un lien restauré n'est plus filtré).
Deux exemples sont livrés **désactivés** : « Ignorer les images de moins de 50 Ko » et « Ignorer les fichiers .txt/.nfo ».

### Règles automatiques (Réglages › Liens › Règles automatiques)

Règles ordonnées avec les mêmes conditions et des **actions** : nom du paquet, sous-dossier de destination, nouveau nom de fichier,
priorité, mot de passe d'archive, extraction automatique oui/non, démarrage automatique oui/non, format média (meilleure vidéo, 1080/720/480p,
mp3, m4a, audio d'origine). Elles s'appliquent **après les filtres** (un lien ignoré ne reçoit aucune règle) et après la vérification du lien,
**dans l'ordre** ; pour un même champ, **la dernière règle qui le définit l'emporte**. Variables : `{host}`, `{page_title}`, `{date}`,
`{ext}`, `{category}` (nom du paquet et sous-dossier) et `{name}`, `{ext}`, `{n}` / `{n:3}` (rename ; `{n}` = position du lien dans son
paquet). L'extension d'origine est conservée sauf si le motif contient `{ext}` ou un point. Une pastille **Règle** sur le lien indique
qu'une règle l'a modifié ; un appui affiche quelle règle a défini quoi. Un exemple est livré **désactivé** (« Audio de soundcloud.com →
paquet Music, MP3 »). Choix de conception : un paquet que l'utilisateur a nommé lui-même n'est jamais renommé par une règle ; le
renommage ne s'applique pas aux médias (yt-dlp nomme le fichier) ni le format média aux fichiers ordinaires.
Les valeurs de dossier, de mot de passe et d'extraction sont mémorisées par téléchargement (Room v5, colonnes `folder`,
`archivePassword`, `autoExtract`) et utilisées par le moteur et l'extracteur.

**Éditeur plein écran** (filtres et règles) : nom, interrupteur, conditions avec erreurs en direct et carte **« Tester sur les liens actuels »**
qui compte combien de liens de l'onglet Liens correspondent (et, pour une règle, montre le résultat des actions sur les premiers).
Une **regex invalide ne plante jamais** : la condition affiche l'erreur, la règle est inactive (et désactivée à l'enregistrement).
Une regex à retour arrière catastrophique est coupée par un budget de lectures et ne correspond pas. Toute la logique (conditions,
unités de taille, variables, ordre/priorité des règles, filtres puis règles) est du Kotlin pur dans `rules/`, sans type Android.

### Statistiques (icône graphique de l'en-tête de Téléchargements, ou Réglages)

L'écran est organisé autour des **sessions de téléchargement**. Une session commence quand le premier téléchargement devient actif et se
termine après **30 s sans rien d'actif** (les courtes pauses ne la coupent pas ; si le moteur attend le réseau avec du travail en file,
elle reste ouverte au plus 10 min). Pendant la session, un échantillon de vitesse par seconde est enregistré depuis t = 0 et la courbe
montre **toute la session** : l'axe du temps se **comprime automatiquement** (au plus ~3600 points gardés ; au-delà, les plus anciens sont
regroupés en intervalles plus gros, en conservant exactement le total d'octets et le pic ; le dessin est ré-échantillonné à la largeur).
Au repos, l'écran affiche la **dernière session** en entier avec son résumé (« 14:02 → 14:18 · 2,3 Go · moy. 8 Mo/s · pic 21 Mo/s · 12 fichiers »)
puis des **cartes** des sessions passées (date, durée, volume, mini-courbe ; défilement horizontal) : un appui affiche la courbe et le résumé.

Sur la courbe : un **point** par fichier terminé (appui : nom et taille), des **bandes grisées** pour les pauses (Wi‑Fi perdu, pause du
planificateur, arrêt manuel ; appui : cause et durée) et une **ligne pointillée** à la limite de vitesse en vigueur (globale ou du
planificateur). Les sessions sont écrites dans Room (table `sessions`, **migration v6 → v7 sans perte**) au démarrage, toutes les 30 s et
à la fin ; les 50 dernières sont conservées, les sessions vides ne le sont pas. La courbe stockée est ramenée à 900 points, les marqueurs
(300 fichiers au plus : les plus gros) sont en JSON compact.

**Historique** : histogramme du volume téléchargé **par jour sur 7 ou 30 jours** (commutateur), dessiné avec le `Canvas` de Compose (sans
bibliothèque de graphiques), axe gradué en valeurs réelles, appui sur une barre pour le jour et le volume ; chiffres tabulaires, thèmes
clair et sombre. En dessous : totaux **aujourd'hui / 7 jours / 30 jours / depuis le début** (octets, fichiers terminés, échoués), vitesse
moyenne (octets ÷ secondes où un téléchargement était actif) et **principaux hôtes**. Le moteur compte les octets réellement lus (par hôte) ;
les agrégats **journaliers** sont écrits dans Room toutes les 5 secondes (table `daily_stats`). Les statistiques démarrent à l'installation
de cette version (rien n'est déduit de l'historique existant). Les graphiques ont une description d'accessibilité (« Session 14:02 à 14:18,
moyenne 8 Mo/s, pic 21 Mo/s… »). La logique (début/fin avec délai de grâce, regroupement, placement des marqueurs, fusion des bandes de
pause, barres par jour, élagage à 50) est du Kotlin pur dans `stats/Sessions.kt`, testé.

### Sauvegarde et restauration (Réglages › Données › Sauvegarde)

**Export** (Storage Access Framework, `CreateDocument`) vers un fichier JSON `{"format": "grappin-backup", "version": 1, ...}` contenant
les réglages, les filtres, les règles, le planificateur et les interrupteurs/options de modules. La case **« Inclure les mots de passe
d'archives »** (désactivée par défaut) ajoute la liste des mots de passe — **en clair** dans le fichier, avertissement affiché ; sans elle,
aucun mot de passe n'est écrit (ni ceux des règles, ni ceux des paquets). La case **« Inclure la file d'attente »** ajoute les liens et paquets non
terminés (jamais les fichiers). **Import** (`OpenDocument`) : le fichier est validé (JSON, bon `format`, `version` entière ≥ 1 et connue,
types des sections), puis une **prévisualisation** (« 21 réglages · 2 filtres · 1 règle · planificateur … ») permet de choisir
**Fusionner** (garde l'existant, ajoute les filtres/règles dont l'identifiant est nouveau, les mots de passe nouveaux, applique les
réglages du fichier) ou **Remplacer** (filtres, règles, mots de passe, modules et file d'attente remplacés par ceux du fichier ; les sections
absentes du fichier ne sont jamais touchées). Les fichiers inconnus, tronqués, de version plus récente ou aux sections abîmées sont refusés
avec un message clair. La file importée est ajoutée **en pause** (liens `http(s)` uniquement).

### Longue durée : stockage et mémoire bornés

Pour une application laissée ouverte des jours avec des milliers de téléchargements (`housekeeping/`, logique pure testée dans `RetentionTest`) :
au démarrage puis **chaque jour**, `Housekeeper` supprime les dossiers de travail (`cache/ytdlp-dl/<id>`), les journaux (`cache/diag/<id>.log`) et les
fichiers `.part` dont le téléchargement n'existe plus ou est terminé/annulé (un téléchargement en échec garde ses fichiers pour reprendre) ; vide
`cache/extract` (au démarrage : tout, ensuite seulement ce qui date de plus de 30 min) ; limite les journaux à **2 Mo** au total (le plus ancien
d'abord, 64 Ko par fichier) ; supprime les statistiques journalières de plus de **730 jours** ; supprime les positions de lecture des fichiers
disparus (seulement si le scan du disque a trouvé des fichiers). Les playlists ne sont jamais purgées (une entrée dont le fichier a disparu s'affiche
« Fichier indisponible »). Côté mémoire : tables du moteur vidées à la fin de chaque tâche, accumulateurs de statistiques des jours passés oubliés,
mémoire des archives déjà extraites bornée (256), pauses/limites d'une session bornées (200), file du lecteur rognée en lecture continue
(50 titres joués conservés), liste Liens limitée à 3000 liens, cache d'images Coil borné (12 % de mémoire, 64 Mo disque). Le lecteur se
déconnecte du service à l'arrêt (`stop()`), le récepteur PiP est désenregistré à la destruction de l'activité. Les portées de coroutines du moteur,
des statistiques et de `YtDlpManager` vivent volontairement autant que le processus (commentées dans le code). **Réglages › Données › Sauvegarde**
affiche l'« Espace utilisé par Grappin » (dossier de cache) et un bouton **Vider le cache** (ne touche ni aux fichiers téléchargés ni aux
téléchargements en attente, en cours ou en pause).

### Doublons (Réglages › Téléchargements › Comportement › Doublons)

Un lien est un doublon s'il correspond à un téléchargement en file, en cours, en pause ou terminé (dont le fichier existe encore) par : le même
**lien normalisé** (schéma et hôte en minuscules, port par défaut, fragment, `/` final et paramètres `utm_*`, `fbclid`, `gclid`, `si`, `feature`
retirés ; toutes les formes YouTube — watch, shorts, embed, live, youtu.be — deviennent un seul identifiant de vidéo), le même **média**
(`extracteur:id` fourni par le moteur, Room v7 → v8 : colonne `mediaKey`) ou le même **fichier** (même nom et même taille dans le même dossier).
Dans l'onglet Liens, la pastille « Déjà téléchargé » / « Déjà dans la file » s'affiche et le lien est décoché (sauf réglage « Garder les deux » ou
« Écraser »). Réglage : **Demander** (défaut : boîte de dialogue Ignorer / Télécharger à nouveau (garder les deux) / Écraser l'ancien, avec « Appliquer à
tous »), **Ignorer**, **Garder les deux**, **Écraser**. L'écrasement supprime l'ancien fichier et sa ligne **seulement après** la fin et la
vérification du nouveau ; si Android n'autorise pas la suppression (fichier non créé par l'application), le nouveau fichier est renommé et une note
l'indique. Le réglage « Si le fichier existe déjà » continue de s'appliquer aux conflits de nom qui ne sont pas des doublons détectés. Colonnes Room v8
`mediaKey`, `dupAction`, `replacesIds` (migration sans perte, `MigrationV8SqlTest`). Logique pure testée : `UrlNormalizerTest`, `DuplicatesTest`.

## Modules par site

Un **module** (`SitePlugin`, dossier `engine/plugins/`) sait résoudre les liens d'un site précis. Dans le
Grappin, avant la résolution générique et l'analyse approfondie, si l'URL correspond à un module activé,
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

puis, depuis `Grappin/` :

```bash
./gradlew assembleDebug                 # APK arm64-v8a : app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
./gradlew assembleDebug -PallAbis=true  # + armeabi-v7a, x86, x86_64 et app-universal-debug.apk
./gradlew testDebugUnitTest    # tests unitaires
```

### APK par ABI (splits)

Python, yt-dlp, FFmpeg et aria2c sont des bibliothèques natives volumineuses (plusieurs dizaines de Mo par architecture).
Par défaut, le build ne produit que **l'APK `arm64-v8a`** (environ 80 Mo), qui convient à presque tous les téléphones
récents. Avec `-PallAbis=true`, il produit aussi `armeabi-v7a` (anciens appareils 32 bits), `x86`/`x86_64` (émulateurs)
et un APK universel (`app-universal-debug.apk`, toutes architectures, environ 230 Mo). Les bibliothèques natives sont extraites sur le disque à l'installation (`packaging.jniLibs.useLegacyPackaging = true`),
comme l'exige youtubedl-android pour exécuter ses binaires.

Les tests couvrent la construction des options yt-dlp (vidéo plafonnée, mp3, m4a, opus, format personnalisé, sous-titres,
SponsorBlock, limite de débit), l'analyse de la vitesse/progression dans les lignes yt-dlp, la conversion du JSON `--dump-single-json`
(fixtures réalistes, sans réseau) en modèle, l'extraction d'URL, l'analyse de pages HTML (`PageAnalyzer`, exploration), l'analyse de `Content-Disposition` / des noms de fichier,
le calcul des plages de segments et la protection contre le zip slip. Nouveaux tests : détection des lots d'archives
multi-parties et ordre des mots de passe, extraction 7z (fixture générée dans le test, y compris 7z multi-volumes, zip slip),
ZIP chiffré (AES) avec essai de plusieurs mots de passe, signature RAR5, analyse des fichiers `.sfv`/`.md5`/`.sha1`/`.sha256` et
calcul CRC32/MD5/SHA‑1/SHA‑256, calcul de la prochaine exécution du planificateur (jours, minuit, changement d'heure), ordre de la
file (priorité puis position), noms uniques `nom (1).ext` et migration Room v3 → v4.

Tests de cette version : conditions des règles (hôte, nom/extensions, catégorie, taille et unités, regex d'URL, source, regex invalides,
regex catastrophique), filtres (ET, premier gagnant, règles désactivées/vides/invalides), règles (ordre, surcharge champ par champ,
variables, média ou fichier), **filtres avant règles**, application dans l'onglet Liens (déplacement de paquet, restauration), format JSON des règles,
agrégation des statistiques (périodes, bascule de jour, hôtes principaux, moyenne), sessions (`SessionsTest` : délai de grâce, regroupement qui conserve octets et pic, marqueurs, bandes de pause, barres par jour, élagage à 50, format de stockage) et **migration Room v6 → v7** (`MigrationV7SqlTest`),
sauvegarde (aller-retour complet, mots de passe exclus partout, entrées invalides, fusion/remplacement, file) et **migration Room v4 → v5**
(SQL exécuté avec JDBC SQLite sur une base v4 remplie, schéma comparé colonne par colonne à celui que Room attend).

Tests de la refonte des Réglages : résumés des lignes d'accueil (téléchargements, planificateur, archives, filtres/règles actifs, modules,
format, sous-titres/SponsorBlock, volume du mois, dernière sauvegarde), recherche (sans accents ni casse, mots-clés français et anglais,
tous les mots requis, titres avant mots-clés), réinitialisation par section, formats des limites de vitesse, parité des chaînes FR/EN
(clés et paramètres) et absence de « yt-dlp » dans les textes de l'interface.

## Installer l'APK

- **Depuis GitHub Actions** : le workflow `.github/workflows/android-jdownloader.yml` construit l'APK
  de debug `arm64-v8a` à chaque push sur la branche `jdownloader`. Ouvrez l'exécution dans l'onglet *Actions*,
  téléchargez l'artefact `grappin-arm64-apk` (un seul fichier d'environ 80 Mo), décompressez-le et installez
  `app-arm64-v8a-debug.apk` (autorisez les sources inconnues sur l'appareil). Seuls les **3 derniers** artefacts
  `grappin-arm64-apk` sont conservés : le workflow supprime les plus anciens avant d'envoyer le nouveau. Pour les autres architectures, lancez le
  workflow à la main (*Run workflow*) en cochant « all_abis » : elles arrivent dans l'artefact `grappin-other-apks`.
- **Depuis un poste de développement** avec un appareil/émulateur connecté en ADB :
  `./gradlew installDebug`.

## Publier une version (mises à jour intégrées)

L'application cherche les mises à jour dans les *releases* du dépôt **public** `Nic69Han/Grappin` (Réglages › À propos).
Le workflow `.github/workflows/grappin-release.yml` du dépôt privé construit l'APK signé et crée cette release.

1. (Facultatif) écrire les notes de la version dans `Grappin/release-notes/X.Y.Z.md` (Markdown simple, en anglais :
   titres, puces `-`, gras). Sans fichier, la release ne contient que « Grappin X.Y.Z ».
2. Créer et pousser le tag, depuis la branche à publier :

   ```bash
   git tag v1.0.0
   git push origin v1.0.0
   ```

   Ou lancer le workflow à la main (*Actions › Grappin release › Run workflow*) en indiquant la version `1.0.0`.
3. Le workflow lance les tests, construit `assembleRelease` (arm64-v8a) avec `-PversionName=1.0.0 -PversionCode=10000`
   (`versionCode = majeur*10000 + mineur*100 + correctif`, mineur et correctif ≤ 99), nomme les fichiers
   `Grappin-1.0.0.apk` et `Grappin-1.0.0.apk.sha256` puis exécute `gh release create v1.0.0 ... --repo Nic69Han/Grappin`.
   Rien n'est envoyé comme artefact dans le dépôt privé. Le tag doit être de la forme `vX.Y.Z` (une release déjà publiée
   n'est jamais écrasée : prenez un nouveau numéro). Le dépôt public doit contenir au moins un commit.

**Côté application** (Réglages › À propos) : « Mises à jour automatiques » (activé par défaut : vérification au lancement puis
au plus une fois par jour via WorkManager, en respectant « Wi‑Fi uniquement »), « Mises à jour bêta » (désactivé : les tags
`-beta` et les pré-releases sont ignorés) et « Rechercher des mises à jour » (version, date et résultat de la dernière vérification).
Quand une version plus récente existe, une carte apparaît en haut des Réglages et une notification (canal « Mises à jour »)
ouvre la fiche : version, taille, notes, « Télécharger et installer ». L'APK est téléchargé dans `cache/updates/` (reprise
possible), sa somme SHA-256 est comparée à celle du fichier `.sha256` de la release, son certificat de signature doit être
celui de l'application installée, puis il est installé via `PackageInstaller` (Android demande l'autorisation « Installer des
applications inconnues » une fois). L'API GitHub est interrogée sans jeton ; un 403 (quota) ou un 404 (aucune release) est ignoré
silencieusement. Les anciens APK de mise à jour sont supprimés au démarrage.

**Secrets** à créer dans le dépôt privé (*Settings › Secrets and variables › Actions*) ; le workflow échoue avec un message
clair si l'un manque, et n'affiche jamais leur valeur :

| Secret | Contenu |
| --- | --- |
| `GRAPPIN_KEYSTORE_B64` | le keystore de signature encodé en base64 (`base64 -w0 grappin-release.jks`) |
| `GRAPPIN_KEYSTORE_PASSWORD` | mot de passe du keystore |
| `GRAPPIN_KEY_ALIAS` | alias de la clé |
| `GRAPPIN_KEY_PASSWORD` | mot de passe de la clé |
| `GRAPPIN_PUBLIC_TOKEN` | jeton GitHub (fine-grained, *Contents : Read and write* sur `Nic69Han/Grappin` uniquement) |

Le keystore se crée une fois (`keytool -genkeypair -v -keystore grappin-release.jks -alias grappin -keyalg RSA -keysize 4096 -validity 10000`)
et se conserve précieusement : **perdre la clé empêche toute mise à jour future** de l'application déjà installée.
En local, sans ces variables d'environnement (`GRAPPIN_KEYSTORE_FILE`, `GRAPPIN_KEYSTORE_PASSWORD`, `GRAPPIN_KEY_ALIAS`,
`GRAPPIN_KEY_PASSWORD`), `./gradlew assembleRelease` fonctionne quand même mais signe avec la clé de debug
(`-PversionName=` et `-PversionCode=` sont facultatifs). L'APK de release est **minifié** (R8 + réduction des ressources, règles dans
`app/proguard-rules.pro`) : il fait environ 15 Mo de moins que le debug ; le fichier `mapping.txt` du build (dans
`app/build/outputs/mapping/release/`, conservé 400 jours par le workflow de release) sert à relire une trace de plantage de cette version.

**Téléphones avec un build de test** : l'APK de debug (GitHub Actions) et l'APK de release n'ont pas la même signature,
Android refuse donc de mettre à jour l'un par l'autre. Il faut **désinstaller Grappin une seule fois** (les téléchargements
déjà enregistrés dans Téléchargements/Grappin restent, mais les réglages et la file sont perdus : exportez une sauvegarde avant)
puis installer l'APK de la première release. Les mises à jour suivantes se font ensuite dans l'application.

## Limitations

- Pas de modules pour hébergeurs premium / sites de partage (hors ce que gère yt-dlp), pas de gestion des captchas,
  pas de décryptage de conteneurs de liens (DLC, CCF…) : uniquement des liens HTTP/HTTPS directs.
- L'analyse de pages ne lit que le HTML reçu : les pages dont le contenu est généré par JavaScript
  (applications monopages, lecteurs vidéo chargés dynamiquement) ne peuvent pas être analysées sans WebView ;
  les liens de streaming `.m3u8` / `.mpd` sont ignorés et un `og:video` pointant vers un lecteur intégré n'est pas retenu.
- Extraction automatique : ZIP, 7z et RAR 1.x–4.x ; **pas de RAR5**, pas de RAR dont les en-têtes sont chiffrés, pas de ZIP
  multi-volumes de type `.z01`. Les extractions de RAR n'ont pas pu être testées avec un vrai fichier RAR (aucun outil pour en
  créer dans l'environnement de développement) ; ZIP et 7z sont testés avec des fichiers générés par les tests.
- Planificateur : WorkManager n'est pas exact, et Android peut refuser de lancer le service de téléchargement depuis l'arrière-plan
  (le moteur reprend alors les téléchargements sans notification tant que le processus vit).
- Les mots de passe d'archives (liste des Réglages, réglages de paquet, règles) sont stockés en clair dans les préférences privées de l'application, et en clair dans une sauvegarde si vous cochez l'option.
- Statistiques : sessions, courbe, marqueurs (points, bandes, limite), cartes et histogramme n'ont été vérifiés que par compilation et tests unitaires de la logique, pas sur un appareil ni un émulateur ; l'enregistreur de sessions (`StatsRecorder`, base Room) n'a pas de test automatisé ; une pause de plus de 30 s coupe la session (sauf attente du réseau), donc seules les pauses courtes ou le Wi‑Fi perdu apparaissent en bandes.
- Règles/filtres : l'interface (éditeurs, statistiques, sauvegarde) n'a pas pu être essayée sur un appareil ; les pastilles « Règle » n'existent que dans l'onglet Liens ; `{page_title}` est vide pour un lien collé qui n'est pas une page.
- Stockage/doublons : le nettoyage, le bouton « Vider le cache », le dialogue de doublons et l'écrasement n'ont été vérifiés que par compilation et tests unitaires de la logique, pas sur un appareil ; la bibliothèque du moteur média garde en interne la sortie complète d'un processus le temps de son exécution (non bornée par l'application) ; deux liens identiques dans un même lot ne sont pas comparés entre eux (seulement à la file et à l'historique).
- Comptes : le navigateur intégré (WebView), le chiffrement par le Keystore Android, l'import cookies.txt via le sélecteur de fichiers et l'envoi effectif des cookies aux sites (dont la lecture du jeton SoundCloud et les mixes personnels) n'ont été vérifiés que par compilation et tests unitaires de la logique (cookies.txt, correspondance RFC 6265, chiffrement avec une clé logicielle, nettoyage des diagnostics), pas sur un appareil ni un émulateur.
- Le téléchargement segmenté dépend du support de `Range` par le serveur (sinon : flux unique, sans reprise).
- FTP / FTPS / SFTP : vérifiés par compilation, tests unitaires de la logique et tests d'intégration sur des serveurs en mémoire (Apache FtpServer, Apache MINA SSHD :
  listage, `stat`, reprise à un décalage, segments parallèles, mauvais mot de passe, règles de clé d'hôte), **pas sur un appareil** : sshj + Bouncy Castle sous Android,
  FTPS contre de vrais serveurs (réutilisation de session TLS, certificats auto‑signés refusés : seuls les certificats valides pour le système sont acceptés), mode actif
  derrière un NAT, noms de fichiers non ASCII, authentification SFTP par clé privée et boîtes de dialogue n'ont pas été essayés. Pas de proxy, pas d'authentification
  SFTP « keyboard‑interactive » avec questions arbitraires, pas de liste de liens symboliques FTP.
- Authentification HTTP (Basic/Digest) et proxies ne sont pas gérés ; les cookies ne le sont que pour les sites enregistrés dans *Comptes* (voir plus haut), avec la limite de la lecture par `CookieManager` (pas d'attributs, cookies de session) et sans regroupement exact des sous‑domaines (le « domaine parent » est déduit sans liste des suffixes publics).
- SoundCloud : les liens de fichier original renvoyés par l'API sont signés et expirent ; un téléchargement
  repris très longtemps après peut échouer (le relancer depuis l'onglet Liens). Le module dépend de l'API
  non documentée du site web, qui peut changer.
- La limite de vitesse est globale (partagée entre tous les téléchargements).
- Médias : l'extraction dépend de yt-dlp et des sites, qui changent souvent (mettre yt-dlp à jour en cas d'erreur) ; les contenus
  protégés par DRM ne fonctionnent pas, ni les contenus privés ou réservés aux abonnés sans compte (voir *Comptes et cookies*) ; les playlists sont limitées à
  200 entrées ; la barre de progression d'un téléchargement vidéo+audio ne recule jamais mais est approximative (deux flux) ;
  l'APK est nettement plus gros qu'avant (voir « APK par ABI »).
- Lecteur intégré : l'APK grossit d'environ 5 Mo (Media3). Le comportement sur appareil n'a pas été validé (notification, écran
  verrouillé, Bluetooth, plein écran paysage, surface vidéo) ; une vidéo ou un fichier supprimé du stockage n'est détecté qu'au moment
  de la lecture ou au rafraîchissement de la bibliothèque. Non validés sur appareil non plus : l'onglet Player, les gestes vidéo, le PiP,
  l'égaliseur, les sous-titres externes, la rotation en plein écran. Pas de boutons aléatoire/répétition dans la notification média.
- Le build de debug est signé avec la clé de debug ; aucune configuration de release / signature n'est fournie.
- Le projet a été compilé et testé unitairement, mais le comportement sur appareil réel n'a pas été
  validé automatiquement dans cet environnement (pas d'émulateur).

## Licence

Grappin est distribué sous **GNU GPL v3** (voir [`LICENSE`](LICENSE)) : il embarque youtubedl-android (GPL-3.0), et
l'application dans son ensemble doit donc être distribuée sous une licence compatible. Composants tiers (aussi listés dans
*Réglages → À propos → Licences open source*) :

| Composant | Licence |
|---|---|
| yt-dlp | Unlicense (domaine public) |
| youtubedl-android (library, ffmpeg, aria2c) | GPL-3.0 |
| FFmpeg (build fourni par youtubedl-android) | LGPL-2.1+ / GPL-2.0+ selon la configuration de compilation |
| aria2 | GPL-2.0-or-later |
| Python embarqué, QuickJS | PSF, MIT |
| Jsoup | MIT |
| NewPipeExtractor (recherche et adresses de lecture YouTube / SoundCloud) | GPL-3.0-or-later |
| Rhino (moteur JavaScript de NewPipeExtractor) | MPL-2.0 |
| nanojson (fork NewPipe), Protocol Buffers lite | Apache-2.0, BSD-3-Clause |
| Figtree (police), OpenDyslexic (fournie par Readium) | SIL Open Font License 1.1 |
| Readium Kotlin toolkit, Readium CSS | BSD-3-Clause |
| Apache Commons Compress, Zip4j, Haze, Compose Reorderable, OkHttp, Coil, Jackson, AndroidX / Compose / Room / WorkManager / **Media3**, coroutines Kotlin | Apache-2.0 |
| XZ for Java | Domaine public / 0BSD |
| Données de « Découvrir » (lues en ligne, rien d'embarqué) : annuaire Radio Browser, catalogue de Project Gutenberg, flux RSS Apple Music, API publique Deezer, paroles de chansons LRCLIB (https://lrclib.net) | Données ouvertes / API publiques |
| Junrar (extraction RAR) | Licence UnRAR (gratuite, extraction seule : interdit de recréer l'algorithme de compression RAR) |

> **Note sur le RAR** : Junrar n'est pas sous licence libre. La licence UnRAR n'est pas compatible avec la GPL ;
> l'éditeur de Grappin a choisi de conserver ce composant et le mentionne à part, dans l'écran « À propos » de l'application
> et ici. Pour une distribution strictement GPL, il suffit de retirer la dépendance `junrar` (ZIP et 7z restent pris en charge).

Le projet n'est affilié ni à Seal, ni à yt-dlp, ni à JDownloader ; le code d'intégration a été écrit pour ce projet sans
reprendre de code de Seal. **Vous êtes responsable du respect des conditions d'utilisation des sites et du droit d'auteur.**
