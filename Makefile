.PHONY: help sources-validate sources-bundle sources-live android-build android-test android-lint android-format android-release android-run android-device-test

GRADLE_ARGS := --no-daemon --max-workers=1 --console=plain
SOURCES_LIVE_ARGS ?= --all --limit 10

help:
	@echo "Ceylon News - Available Commands"
	@echo "  make sources-validate     - Validate the bundled source catalog"
	@echo "  make sources-bundle      - Build the deterministic source bundle"
	@echo "  make sources-live        - Audit configured sources against live publisher pages"
	@echo "  make android-build       - Build the Android debug APK"
	@echo "  make android-test        - Run JVM and Android unit tests"
	@echo "  make android-lint        - Run formatting, lint and source-rule gates"
	@echo "  make android-format      - Apply Android formatting"
	@echo "  make android-release     - Build the Android release bundle (AAB)"
	@echo "  make android-run         - Install the debug app on a device"
	@echo "  make android-device-test - Run Android instrumentation tests on a device"

sources-validate:
	cd mobile && ./gradlew :tools:sources:validate :tools:sources:verifyBundledBundle $(GRADLE_ARGS)

sources-bundle:
	cd mobile && ./gradlew :tools:sources:publishBundle $(GRADLE_ARGS)

sources-live:
	cd mobile && ./gradlew :tools:sources:live --args="$(SOURCES_LIVE_ARGS)" $(GRADLE_ARGS)

android-build:
	cd mobile && ./gradlew :app:assembleDebug $(GRADLE_ARGS)

android-test:
	cd mobile && ./gradlew test testDebugUnitTest $(GRADLE_ARGS)

android-lint:
	cd mobile && ./gradlew spotlessCheck lintDebug verifySourceRules $(GRADLE_ARGS)

android-format:
	cd mobile && ./gradlew spotlessApply $(GRADLE_ARGS)

android-release:
	cd mobile && ./gradlew :app:bundleRelease $(GRADLE_ARGS)

android-run:
	cd mobile && ./gradlew :app:installDebug $(GRADLE_ARGS)

android-device-test:
	cd mobile && ./gradlew :app:connectedDebugAndroidTest $(GRADLE_ARGS)
