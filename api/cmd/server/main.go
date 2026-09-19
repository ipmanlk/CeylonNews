package main

import (
	"context"
	"log/slog"
	"os"
	"os/signal"
	"syscall"

	"ipmanlk/cnapi/internal/app"

	_ "modernc.org/sqlite"
)

func main() {
	os.Exit(run())
}

// run starts the application and returns the process exit code. The HTTP
// listener owns the lifecycle: a signal, or a listener failure, both end this
// function once the server has been given its own deadline to drain.
func run() int {
	ctx, cancel := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer cancel()

	application, err := app.New(ctx)
	if err != nil {
		slog.Error("failed to initialize application", "error", err)
		return 1
	}

	slog.Info("Ceylon News Backend started successfully")

	serverErr := make(chan error, 1)
	go func() {
		if err := application.HTTPServer.Start(); err != nil {
			serverErr <- err
		}
	}()

	if application.Config.Scheduler.Enabled {
		if err := application.Scheduler.Start(ctx); err != nil {
			slog.Error("failed to start scheduler", "error", err)
			shutdown(application)
			return 1
		}
		slog.Info("periodic scraping enabled", "interval", application.Config.Scheduler.ScrapeInterval)
	} else {
		slog.Info("periodic scraping disabled")
	}

	exitCode := 0
	select {
	case <-ctx.Done():
		slog.Info("received shutdown signal")
	case err := <-serverErr:
		slog.Error("HTTP server stopped unexpectedly", "error", err)
		exitCode = 1
	}

	shutdown(application)
	return exitCode
}

// shutdown stops the server with a fresh deadline. The context that reported
// the signal is already cancelled by the time this runs, so reusing it would
// abort the drain immediately.
func shutdown(application *app.App) {
	ctx, cancel := context.WithTimeout(context.Background(), application.Config.HTTP.ShutdownTimeout)
	defer cancel()

	if err := application.Close(ctx); err != nil {
		slog.Error("error during application shutdown", "error", err)
	}
}
