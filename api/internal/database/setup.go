// Package database provides schema setup and migration entry points.
package database

import (
	"database/sql"

	"ipmanlk/cnapi/internal/database/migrations"
	_ "modernc.org/sqlite"
)

// InitializeDatabase runs all embedded goose migrations.
func InitializeDatabase(db *sql.DB) error {
	return migrations.Run(db)
}
