package fetcher

import (
	"context"
	"errors"
	"testing"
	"time"
)

// TestRetryPolicyRetriesUntilSuccess checks that transient failures are tried
// again up to the attempt limit and then succeed.
func TestRetryPolicyRetriesUntilSuccess(t *testing.T) {
	policy := RetryPolicy{MaxAttempts: 3, BaseBackoff: time.Millisecond, MaxBackoff: 5 * time.Millisecond}

	attempts := 0
	err := policy.Do(context.Background(), "test", func() error {
		attempts++
		if attempts < 3 {
			return &RetryableError{Err: errors.New("temporary")}
		}
		return nil
	})

	if err != nil {
		t.Fatalf("expected success after retries, got %v", err)
	}
	if attempts != 3 {
		t.Fatalf("expected 3 attempts, got %d", attempts)
	}
}

// TestRetryPolicyStopsOnPermanentError checks that a non-retryable error is
// returned after a single attempt.
func TestRetryPolicyStopsOnPermanentError(t *testing.T) {
	policy := RetryPolicy{MaxAttempts: 3, BaseBackoff: time.Millisecond, MaxBackoff: 5 * time.Millisecond}

	attempts := 0
	err := policy.Do(context.Background(), "test", func() error {
		attempts++
		return errors.New("permanent")
	})

	if err == nil {
		t.Fatal("expected an error")
	}
	if attempts != 1 {
		t.Fatalf("expected 1 attempt for a permanent error, got %d", attempts)
	}
}

// TestRetryPolicyHonoursRetryAfter checks that a server Retry-After hint wins
// over the computed exponential backoff.
func TestRetryPolicyHonoursRetryAfter(t *testing.T) {
	// The base backoff is an hour, so the test only passes quickly when the
	// Retry-After hint is used instead.
	policy := RetryPolicy{MaxAttempts: 2, BaseBackoff: time.Hour, MaxBackoff: time.Hour}

	start := time.Now()
	attempts := 0
	err := policy.Do(context.Background(), "test", func() error {
		attempts++
		if attempts == 1 {
			return &RetryableError{Err: errors.New("slow down"), RetryAfter: 20 * time.Millisecond}
		}
		return nil
	})
	elapsed := time.Since(start)

	if err != nil {
		t.Fatalf("expected success, got %v", err)
	}
	if elapsed < 20*time.Millisecond {
		t.Fatalf("expected the Retry-After delay to be honoured, elapsed %v", elapsed)
	}
}

// TestRetryPolicyGivesUp checks that the last retryable error is returned when
// every attempt fails.
func TestRetryPolicyGivesUp(t *testing.T) {
	policy := RetryPolicy{MaxAttempts: 2, BaseBackoff: time.Millisecond, MaxBackoff: 2 * time.Millisecond}

	attempts := 0
	err := policy.Do(context.Background(), "test", func() error {
		attempts++
		return &RetryableError{Err: errors.New("still failing")}
	})

	if err == nil {
		t.Fatal("expected an error after all attempts")
	}
	if attempts != 2 {
		t.Fatalf("expected 2 attempts, got %d", attempts)
	}
}
