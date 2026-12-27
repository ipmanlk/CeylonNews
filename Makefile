.PHONY: help sources-validate sources-bundle sources-build sources-release sources-verify sources-keygen sources-robots sources-engine-level sources-live sources-show sources-try sources-capture sources-test sources-read sources-diff sources-walk sources-check sources-nightly sources-drill android-build android-build-serial android-compile android-check android-test android-lint android-format android-release android-run android-device-test release-check

# Normal targets reuse the Gradle daemon and its default worker count. The
# serial targets keep the old low-memory behaviour for constrained machines.
GRADLE_ARGS ?= --console=plain
SERIAL_GRADLE_ARGS ?= --no-daemon --max-workers=1 --console=plain
SOURCES_LIVE_ARGS ?= --all --limit 10

help:
	@echo "Ceylon News - Available Commands"
	@echo "  make sources-validate     - Validate the bundled source catalog"
	@echo "  make sources-bundle       - Sign the local source bundle without a version bump"
	@echo "  make sources-build        - Build and sign a recipe bundle preview under build/sources-preview/"
	@echo "  make sources-release      - Run robots and tests, sign the next version and write sources/dist/ (FORCE=1, DRY_RUN=1, REASON=, URL=, FROM=)"
	@echo "  make sources-verify       - Download and check a published bundle exactly as the app would (URL=, LOCAL=1 for a loopback test)"
	@echo "  make sources-keygen       - Make an ML-DSA-65 key pair and print only the public half (KEY_FILE=, KEY_ID=)"
	@echo "  make sources-robots       - Check every recipe address against robots.txt (optional ID=)"
	@echo "  make sources-engine-level - Record an app version's engine level (VERSION=, optional LEVEL=)"
	@echo "  make sources-live        - Audit configured sources against live publisher pages"
	@echo "  make sources-show        - Print one merged recipe with the file each value came from (ID=publisher/language)"
	@echo "  make sources-try         - Run one recipe live and print every phase (ID=publisher/language, optional URL=)"
	@echo "  make sources-capture     - Save the pages a pipeline reads in SOURCES_CORPUS or this checkout's corpus/ (ID=publisher/language)"
	@echo "  make sources-test        - Compare saved pages with expected results (optional ID=, ACCEPT=1)"
	@echo "  make sources-read        - Print the saved articles' text, dates and images (ID=publisher/language)"
	@echo "  make sources-diff        - List pipelines whose output changed since the last bundle or commit"
	@echo "  make sources-walk        - Walk older pages and check order, dates, repeats, the end and covers (ID=publisher/language, PAGES=)"
	@echo "  make sources-check       - Run latest, one history page and two articles for every pipeline that needs no browser (optional ID=, FRESH=1)"
	@echo "  make sources-nightly     - Run the daily check, compare with recent clean runs, alert after two bad nights and keep 60 daily reports"
	@echo "  make sources-drill       - Run every break drill: each old recipe must fail and its edited recipe must pass (report: tools/sources/build/drills/report.md)"
	@echo "  make android-build       - Build the Android debug APK"
	@echo "  make android-build-serial - Build the debug APK without a daemon or worker pool"
	@echo "  make android-compile     - Compile the app Kotlin without packaging"
	@echo "  make android-check       - Run formatting and source-rule checks only"
	@echo "  make android-test        - Run JVM and Android unit tests"
	@echo "  make android-lint        - Run formatting, lint and source-rule gates"
	@echo "  make android-format      - Apply Android formatting"
	@echo "  make android-release     - Build the Android release bundle (AAB)"
	@echo "  make android-run         - Install the debug app on a device"
	@echo "  make android-device-test - Run Android instrumentation tests on a device"
	@echo "  make release-check       - Validate sources, lint, test and build the release bundle"

sources-validate:
	./gradlew :tools:sources:validate :tools:sources:verifyBundledBundle $(GRADLE_ARGS)

sources-bundle:
	./gradlew :tools:sources:publishBundle $(GRADLE_ARGS)

sources-build:
	./gradlew :tools:sources:publishRecipeBundle -PsourceDistDirectory=build/sources-preview $(GRADLE_ARGS)

sources-release:
	@tools/sources/run.sh release $(if $(filter 1,$(FORCE)),--force) $(if $(filter 1,$(DRY_RUN)),--dry-run) $(if $(REASON),--reason="$(REASON)") $(if $(URL),--url=$(URL)) $(if $(FROM),--from="$(FROM)")

sources-verify:
	@test -n "$(URL)" || { echo "URL is required, for example URL=https://your-host.example/recipes"; exit 1; }
	@tools/sources/run.sh verify "$(URL)" $(if $(filter 1,$(LOCAL)),--local)

sources-keygen:
	@test -n "$(KEY_FILE)" || { echo "KEY_FILE is required, for example KEY_FILE=$$HOME/offline/spare-key.pem"; exit 1; }
	@test -n "$(KEY_ID)" || { echo "KEY_ID is required, for example KEY_ID=ceylonnews-sources-spare-ml-dsa-65-v1"; exit 1; }
	@tools/sources/run.sh keygen "$(KEY_FILE)" "$(KEY_ID)"

sources-robots:
	@tools/sources/run.sh robots $(ID)

sources-engine-level:
	@test -n "$(VERSION)" || { echo "VERSION is required, for example VERSION=11.0.1"; exit 1; }
	@tools/sources/run.sh engine-level "$(VERSION)" $(LEVEL)

sources-live:
	./gradlew :tools:sources:live --args="$(SOURCES_LIVE_ARGS)" $(GRADLE_ARGS)

sources-show:
	@test -n "$(ID)" || { echo "ID is required, for example ID=hiru-news/si"; exit 1; }
	./gradlew :tools:sources:showRecipe -PsourceId=$(ID) $(GRADLE_ARGS)

sources-try:
	@test -n "$(ID)" || { echo "ID is required, for example ID=hiru-news/si"; exit 1; }
	@tools/sources/run.sh try "$(ID)" $(URL)

sources-capture:
	@test -n "$(ID)" || { echo "ID is required, for example ID=hiru-news/si"; exit 1; }
	@tools/sources/run.sh capture "$(ID)"

sources-test:
	@tools/sources/run.sh test $(ID) $(if $(filter 1,$(ACCEPT)),--accept)

sources-read:
	@test -n "$(ID)" || { echo "ID is required, for example ID=hiru-news/si"; exit 1; }
	@tools/sources/run.sh read "$(ID)"

sources-diff:
	@tools/sources/run.sh diff

sources-walk:
	@test -n "$(ID)" || { echo "ID is required, for example ID=newswire/en"; exit 1; }
	@tools/sources/run.sh walk "$(ID)" $(if $(PAGES),$(PAGES),3)

sources-check:
	@tools/sources/run.sh check $(ID) $(if $(filter 1,$(FRESH)),--fresh)

sources-nightly:
	@tools/sources/run.sh check --nightly

sources-drill:
	./gradlew :tools:sources:cleanTest :tools:sources:test --tests 'xyz.navinda.ceylonnews.sources.drills.*' $(GRADLE_ARGS)
	@cat tools/sources/build/drills/report.md

android-build:
	./gradlew :app:assembleDebug $(GRADLE_ARGS)

android-build-serial:
	./gradlew :app:assembleDebug $(SERIAL_GRADLE_ARGS)

android-compile:
	./gradlew :app:compileDebugKotlin $(GRADLE_ARGS)

android-check:
	./gradlew spotlessCheck verifySourceRules $(GRADLE_ARGS)

android-test:
	./gradlew test testDebugUnitTest $(GRADLE_ARGS)

android-lint:
	./gradlew spotlessCheck lint verifySourceRules $(GRADLE_ARGS)

android-format:
	./gradlew spotlessApply $(GRADLE_ARGS)

android-release:
	./gradlew :app:bundleRelease $(GRADLE_ARGS)

android-run:
	./gradlew :app:installDebug $(GRADLE_ARGS)

android-device-test:
	./gradlew :app:connectedDebugAndroidTest $(GRADLE_ARGS)

release-check: sources-validate android-lint android-test android-release
