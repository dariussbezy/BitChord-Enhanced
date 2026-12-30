#!/usr/bin/env python3
"""Writes release.json beside an IPA: what the app and the install page check a
release's file against. Goes up with the IPA.

usage: scripts/ios-release-json.py <IPA>
"""
import hashlib
import json
from pathlib import Path
import plistlib
import sys
import zipfile

ipa = Path(sys.argv[1])
data = ipa.read_bytes()
with zipfile.ZipFile(ipa) as archive:
    info = plistlib.loads(archive.read('Payload/BitChord.app/Info.plist'))
version, build = info['CFBundleShortVersionString'], int(info['CFBundleVersion'])
if ipa.name != f'BitChord-{version}-build{build}-ios-unsigned.ipa':
    sys.exit(f'{ipa.name} is not what its app says it is: {version} (build {build})')
manifest = dict(schema=1, version=version, build=build, revision=info.get('BitChordRevision', 'unknown'), artifacts=[
    dict(platform='ios', name=ipa.name, sha256=hashlib.sha256(data).hexdigest(),
         minimumOS='iOS ' + info['MinimumOSVersion'], installation='sign-and-install')])
out = ipa.with_name('release.json')
out.write_text(json.dumps(manifest, indent=2) + '\n')
print('Wrote', out)
