"""One definition of the build stamp, so the page and vbv-build.txt always agree.

The stamp is ``<client version>+<first 8 characters of the commit>``. Both parts come from the
environment: workflow 02 sets ``VBV_CLIENT_VERSION`` from its input and ``VBV_BUILD_COMMIT`` from
``github.sha``. A local run has no commit, so the stamp ends in ``+dev`` and the launcher does not
look for a newer build.

The launcher prints the stamp in its footer and on its Settings page, and the split site serves the
same string in ``vbv-build.txt``. When the two differ, the page in the browser is older than the
build on the host, which is what a stale cache looks like.
"""
from datetime import date
import os
import re

_VERSION = re.compile(r"[0-9A-Za-z][0-9A-Za-z._+-]{0,31}")
_COMMIT = re.compile(r"[0-9a-fA-F]{7,40}")
_DATE = re.compile(r"\d{4}-\d{2}-\d{2}")


def version():
    value = (os.environ.get("VBV_CLIENT_VERSION") or "").strip()
    return value if _VERSION.fullmatch(value) else "0.0.0-dev"


def commit():
    value = (os.environ.get("VBV_BUILD_COMMIT") or "").strip()
    return value[:8] if _COMMIT.fullmatch(value) else "dev"


def stamp():
    return version() + "+" + commit()


def built():
    value = (os.environ.get("VBV_BUILD_DATE") or "").strip()
    return value if _DATE.fullmatch(value) else date.today().isoformat()
