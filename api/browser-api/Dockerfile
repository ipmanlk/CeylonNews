# Keep the Python version in step with browser-api/mise.toml. Mise manages
# the local toolchain only; the image stays on the official Python base to
# keep production builds minimal.
FROM python:3.11-slim

# Install system dependencies
RUN apt-get update && apt-get install -y \
    wget \
    gnupg \
    unzip \
    curl \
    && rm -rf /var/lib/apt/lists/*

# Install Chrome
RUN wget -q -O - https://dl.google.com/linux/linux_signing_key.pub | gpg --dearmor -o /usr/share/keyrings/google-chrome.gpg \
    && echo "deb [arch=amd64 signed-by=/usr/share/keyrings/google-chrome.gpg] http://dl.google.com/linux/chrome/deb/ stable main" >> /etc/apt/sources.list.d/google-chrome.list \
    && apt-get update \
    && apt-get install -y google-chrome-stable \
    && rm -rf /var/lib/apt/lists/*

# Pin the chromedriver that matches the Chrome build so the service never
# downloads one at request time. Chrome for Testing publishes both.
RUN CHROME_VERSION="$(google-chrome --version | awk '{print $3}')" \
    && curl -fsSL --retry 3 -o /tmp/chromedriver.zip \
        "https://storage.googleapis.com/chrome-for-testing-public/${CHROME_VERSION}/linux64/chromedriver-linux64.zip" \
    && unzip -q /tmp/chromedriver.zip -d /tmp/chromedriver \
    && install -m 0755 /tmp/chromedriver/chromedriver-linux64/chromedriver /usr/local/bin/chromedriver \
    && rm -rf /tmp/chromedriver /tmp/chromedriver.zip

# Set working directory
WORKDIR /app

# Copy requirements and install Python dependencies
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

# Copy application code
COPY app.py .

# Create non-root user. The chromedriver is owned by it because the stealth
# patcher rewrites the binary in place on first use.
RUN useradd -m -u 1000 scraper \
    && chown -R scraper:scraper /app \
    && chown scraper:scraper /usr/local/bin/chromedriver
USER scraper

# Expose port
EXPOSE 8000

# Run the application with Gunicorn. One worker owns one browser, and the
# threads queue on the service's own semaphore instead of starting more
# Chrome processes. Threads must outnumber the queue, otherwise every thread
# is blocked waiting and nobody is left to answer 503 when it is full. The
# timeout must cover a queue wait plus a slow page.
CMD ["gunicorn", "-w", "1", "-k", "gthread", "--threads", "16", "-b", "0.0.0.0:8000", "--timeout", "180", "--graceful-timeout", "30", "--access-logfile", "-", "--error-logfile", "-", "app:app"]
