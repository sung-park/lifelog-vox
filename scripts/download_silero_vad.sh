#!/bin/bash

# Download Silero VAD ONNX model
# Based on official silero-vad repository

set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(dirname "$SCRIPT_DIR")"
ASSETS_DIR="$PROJECT_ROOT/app/src/main/assets"
MODEL_FILE="silero_vad.onnx"

# Version to download (v5.1.1 is stable)
VERSION="v5.1.1"
MODEL_URL="https://github.com/snakers4/silero-vad/releases/download/$VERSION/$MODEL_FILE"

echo "🔽 Downloading Silero VAD model..."
echo "   Version: $VERSION"
echo "   URL: $MODEL_URL"
echo ""

# Create assets directory if it doesn't exist
mkdir -p "$ASSETS_DIR"

# Download the model
if command -v curl &> /dev/null; then
    curl -L "$MODEL_URL" -o "$ASSETS_DIR/$MODEL_FILE"
elif command -v wget &> /dev/null; then
    wget -O "$ASSETS_DIR/$MODEL_FILE" "$MODEL_URL"
else
    echo "❌ Error: Neither curl nor wget found. Please install one of them."
    exit 1
fi

# Verify download
if [ ! -f "$ASSETS_DIR/$MODEL_FILE" ]; then
    echo "❌ Error: Model file not found after download"
    exit 1
fi

# Check file size (should be around 2MB)
FILE_SIZE=$(stat -f%z "$ASSETS_DIR/$MODEL_FILE" 2>/dev/null || stat -c%s "$ASSETS_DIR/$MODEL_FILE" 2>/dev/null)
FILE_SIZE_MB=$((FILE_SIZE / 1024 / 1024))

echo "✅ Model downloaded successfully!"
echo "   Location: $ASSETS_DIR/$MODEL_FILE"
echo "   Size: ${FILE_SIZE_MB}MB"

# Basic validation
if [ "$FILE_SIZE" -lt 1000000 ]; then
    echo "⚠️  Warning: File size seems too small (${FILE_SIZE} bytes)"
    echo "   The model might be corrupted or the download failed"
fi

echo ""
echo "🎉 Silero VAD model ready for use!"
echo ""
echo "Next steps:"
echo "  1. Build the project: ./gradlew assembleDebug"
echo "  2. The model will be bundled in the APK assets"