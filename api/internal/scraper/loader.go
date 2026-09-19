package scraper

import (
	"fmt"
	"log/slog"
	"os"
	"path/filepath"
	"strings"
)

func LoadConfigs(sourcesPath string) ([]Config, error) {
	entries, err := os.ReadDir(sourcesPath)
	if err != nil {
		return nil, fmt.Errorf("failed to read sources directory: %w", err)
	}

	var configs []Config
	var loadErrors []string
	seenIDs := make(map[string]string) // id -> filename for duplicate detection

	for _, entry := range entries {
		if filepath.Ext(entry.Name()) != ".yaml" {
			continue
		}

		path := filepath.Join(sourcesPath, entry.Name())
		cfg, err := LoadConfig(path)
		if err != nil {
			loadErrors = append(loadErrors, fmt.Sprintf("%s: %v", entry.Name(), err))
			continue
		}

		// Check for duplicate IDs
		if existingFile, exists := seenIDs[cfg.ID]; exists {
			loadErrors = append(loadErrors, fmt.Sprintf("%s: duplicate source id %q (also in %s)", entry.Name(), cfg.ID, existingFile))
			continue
		}
		seenIDs[cfg.ID] = entry.Name()

		configs = append(configs, *cfg)
	}

	if len(configs) == 0 {
		if len(loadErrors) > 0 {
			return nil, fmt.Errorf("no valid source configurations found in %s:\n%s", sourcesPath, strings.Join(loadErrors, "\n"))
		}
		return nil, fmt.Errorf("no valid source configurations found in %s", sourcesPath)
	}

	if len(loadErrors) > 0 {
		slog.Warn("loaded source configurations with errors",
			"count", len(configs),
			"errors", len(loadErrors),
			"details", strings.Join(loadErrors, "; "),
		)
	} else {
		slog.Info("loaded source configurations", "count", len(configs))
	}
	return configs, nil
}
