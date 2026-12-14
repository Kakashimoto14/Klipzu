import os
import tempfile

# Tests use local fixtures, so allow any host and keep files in a temp dir.
os.environ.setdefault("KLIPZU_ALLOW_ANY_HOST", "1")
os.environ.setdefault("KLIPZU_TRUST_PROXY", "0")
os.environ.setdefault("KLIPZU_WORK_DIR", tempfile.mkdtemp(prefix="klipzu-test-"))
