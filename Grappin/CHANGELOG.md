# Changelog

All notable changes to Grappin are documented here. The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and the project follows [Semantic Versioning](https://semver.org/spec/v2.0.0.html) (see `RELEASING.md`).
`release-notes/<version>.md` is the text the GitHub release shows for each version.

## [Unreleased]

### Added
- Built-in EPUB reader: opens books from the Downloads list or from other apps, remembers the exact page, with bookmarks, contents, search in the book, text settings (size, font, line spacing, margins, Paper / Light / Sepia / Night themes, pages or scroll), and a mini-player so you can read while listening. Protected (DRM) books are recognised and refused. EPUBs show their cover and progress in the Downloads list.
- Pre-release versions (`-alpha.N`, `-beta.N`, `-rc.N`) with a versionCode that follows SemVer precedence; `version.properties` is the single source of the version.
- The About page shows a Beta / Alpha / RC badge for a pre-release build, the update channel, and credits the author.
- Release notes of a pre-release are marked as such in the update sheet.

### Changed
- A pre-release build records the beta update channel on first run, so testers stay on it after the stable release (until they turn it off).
- The release workflow accepts pre-release tags, publishes them as pre-releases, and requires the tag to match `version.properties` and a release-notes file.

## [1.0.0]

The first public release.

### Added
- Paste any link and download it: files, videos, music and whole pages of links, queued and resumed for you.
- Built-in player with background playback, lock-screen controls, equalizer and picture-in-picture.
- FTP, FTPS and SFTP servers, password-protected archives (ZIP, 7z, RAR) and automatic extraction.
- Smart rules and filters, a scheduler, daily statistics and one-tap backup and restore.
- Available in English, French, Spanish, Portuguese and Chinese.
- Free, no ads, no account needed.

[Unreleased]: https://github.com/Nic69Han/Grappin/compare/v1.0.0...HEAD
[1.0.0]: https://github.com/Nic69Han/Grappin/releases/tag/v1.0.0
