package database

import (
	"context"
	"fmt"
	"io/fs"
	"log"
	"slices"
	"sort"

	"github.com/jackc/pgx/v5/pgxpool"
)

func MigrateAll(ctx context.Context, pool *pgxpool.Pool) error {
	log.Printf("Applying database migrations")
	if pool == nil {
		return fmt.Errorf("pgxpool.Pool is nil")
	}

	if err := createMigrationTable(ctx, pool); err != nil {
		return fmt.Errorf("ensure schema_migrations table: %w", err)
	}

	applied, err := getAppliedMigrations(ctx, pool)
	if err != nil {
		return fmt.Errorf("load applied migrations: %w", err)
	}

	paths, err := fs.Glob(Files, "migrations/*.sql")
	if err != nil {
		return fmt.Errorf("list migration files: %w", err)
	}
	sort.Strings(paths)

	for _, path := range paths {
		name := path[len("migrations/"):]
		if slices.Contains(applied, name) {
			continue
		}

		content, err := fs.ReadFile(Files, path)
		if err != nil {
			return fmt.Errorf("read migration %s: %w", name, err)
		}

		if err := applyMigration(ctx, pool, name, string(content)); err != nil {
			return fmt.Errorf("apply migration %s: %w", name, err)
		}
		log.Printf("Applied migration %s", name)
	}

	return nil
}

func applyMigration(ctx context.Context, pool *pgxpool.Pool, name, query string) error {
	tx, err := pool.Begin(ctx)
	if err != nil {
		return err
	}

	// Incase of a migration failure, the db will not be in a partially migrated state.
	defer func() {
		_ = tx.Rollback(ctx)
	}()

	if _, err := tx.Exec(ctx, query); err != nil {
		return err
	}

	const insertSQL = `
	INSERT INTO schema_migrations (name)
	VALUES ($1)`
	if _, err := tx.Exec(ctx, insertSQL, name); err != nil {
		return err
	}

	return tx.Commit(ctx)
}

func createMigrationTable(ctx context.Context, pool *pgxpool.Pool) error {
	const ddl = `
    CREATE TABLE IF NOT EXISTS schema_migrations (
	name        TEXT PRIMARY KEY,
	applied_at  TIMESTAMPTZ NOT NULL DEFAULT now()
    );`
	_, err := pool.Exec(ctx, ddl)
	return err
}

func getAppliedMigrations(ctx context.Context, pool *pgxpool.Pool) ([]string, error) {
	rows, err := pool.Query(ctx, `SELECT name FROM schema_migrations`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var applied []string
	for rows.Next() {
		var name string
		if err := rows.Scan(&name); err != nil {
			return nil, err
		}
		applied = append(applied, name)
	}
	return applied, rows.Err()
}
