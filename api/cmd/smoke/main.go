// Command smoke checks a deployed API without a database of its own. It is meant
// for the staging gate, where the deployment URL is supplied.
package main

import (
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"strings"
	"time"

	"ipmanlk/cnapi/internal/version"
)

const (
	requestTimeout    = 15 * time.Second
	feedPath          = "/api/v2/articles"
	healthPath        = "/api/v2/health"
	problemJSONType   = "application/problem+json"
	unknownBuildValue = "unknown"
)

func main() {
	baseURL := flag.String("base-url", "", "deployment root, for example https://cnapi.navinda.me")
	expectSHA := flag.String("expect-sha", version.SHA, "git SHA the deployment must report")
	flag.Parse()

	if *baseURL == "" {
		fmt.Fprintln(os.Stderr, "smoke: -base-url is required")
		os.Exit(2)
	}

	if err := run(*baseURL, *expectSHA, http.DefaultClient); err != nil {
		fmt.Fprintf(os.Stderr, "smoke: %v\n", err)
		os.Exit(1)
	}
	fmt.Println("smoke: health, feed, ETag and problem responses are correct")
}

func run(baseURL, expectSHA string, client *http.Client) error {
	root, err := url.Parse(strings.TrimRight(baseURL, "/"))
	if err != nil {
		return fmt.Errorf("invalid base-url: %w", err)
	}
	client.Timeout = requestTimeout

	if err := checkHealth(client, root, expectSHA); err != nil {
		return err
	}
	if err := checkFeedAndETag(client, root); err != nil {
		return err
	}
	if err := checkBadCursor(client, root); err != nil {
		return err
	}
	return nil
}

type healthBody struct {
	Status string `json:"status"`
	GitSHA string `json:"git_sha"`
}

func checkHealth(client *http.Client, root *url.URL, expectSHA string) error {
	response, err := get(client, root.JoinPath(healthPath), nil)
	if err != nil {
		return fmt.Errorf("health request failed: %w", err)
	}
	defer response.Body.Close()

	body, err := io.ReadAll(response.Body)
	if err != nil {
		return err
	}
	if response.StatusCode != http.StatusOK {
		return fmt.Errorf("health returned %d: %s", response.StatusCode, body)
	}

	var health healthBody
	if err := json.Unmarshal(body, &health); err != nil {
		return fmt.Errorf("health body is not JSON: %w", err)
	}
	if expectSHA == "" || expectSHA == unknownBuildValue {
		return nil
	}
	if health.GitSHA != expectSHA {
		return fmt.Errorf("health reports git_sha %q, want %q", health.GitSHA, expectSHA)
	}
	return nil
}

func checkFeedAndETag(client *http.Client, root *url.URL) error {
	feedURL := root.JoinPath(feedPath)
	query := feedURL.Query()
	query.Set("page_size", "5")
	feedURL.RawQuery = query.Encode()

	response, err := get(client, feedURL, nil)
	if err != nil {
		return fmt.Errorf("feed request failed: %w", err)
	}
	defer response.Body.Close()

	if response.StatusCode != http.StatusOK {
		body, _ := io.ReadAll(response.Body)
		return fmt.Errorf("feed returned %d: %s", response.StatusCode, body)
	}

	etag := response.Header.Get("ETag")
	if etag == "" {
		return errors.New("feed response has no ETag")
	}

	revalidated, err := get(client, feedURL, map[string]string{"If-None-Match": etag})
	if err != nil {
		return fmt.Errorf("revalidation request failed: %w", err)
	}
	defer revalidated.Body.Close()

	if revalidated.StatusCode != http.StatusNotModified {
		return fmt.Errorf("revalidation returned %d, want 304", revalidated.StatusCode)
	}
	return nil
}

func checkBadCursor(client *http.Client, root *url.URL) error {
	feedURL := root.JoinPath(feedPath)
	query := feedURL.Query()
	query.Set("cursor", "not-a-real-cursor")
	feedURL.RawQuery = query.Encode()

	response, err := get(client, feedURL, nil)
	if err != nil {
		return fmt.Errorf("bad-cursor request failed: %w", err)
	}
	defer response.Body.Close()

	if response.StatusCode != http.StatusBadRequest {
		return fmt.Errorf("bad cursor returned %d, want 400", response.StatusCode)
	}
	contentType := response.Header.Get("Content-Type")
	if !strings.HasPrefix(contentType, problemJSONType) {
		return fmt.Errorf("bad cursor content type is %q, want %s", contentType, problemJSONType)
	}

	body, err := io.ReadAll(response.Body)
	if err != nil {
		return err
	}
	var problem struct {
		Code string `json:"code"`
	}
	if err := json.Unmarshal(body, &problem); err != nil {
		return fmt.Errorf("problem body is not JSON: %w", err)
	}
	if problem.Code == "" {
		return errors.New("problem body has no code")
	}
	return nil
}

func get(client *http.Client, target *url.URL, headers map[string]string) (*http.Response, error) {
	request, err := http.NewRequest(http.MethodGet, target.String(), nil)
	if err != nil {
		return nil, err
	}
	request.Header.Set("Accept", "application/json")
	for name, value := range headers {
		request.Header.Set(name, value)
	}
	return client.Do(request)
}
