# Offline archive inventory

This tool creates a local JSON inventory of files and verifies ZIP container
integrity. It is intentionally limited to file-level bookkeeping:

- records relative path, byte size, modification time, and SHA-256;
- checks ZIP CRC/container integrity and lists member names and sizes;
- does not download data, parse CSV rows, assess candle values, or connect to
  the app's analysis or signal components.

## Run

```bash
python tools/local_archive/manifest.py /path/to/archive-folder \
  --output /path/to/archive-manifest.json
```

The output is a reproducibility/inventory record, not proof that the contents
are factually accurate or complete.
