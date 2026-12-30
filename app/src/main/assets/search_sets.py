"""Metadata only. The bundled scsearch extractor searches tracks exclusively."""
import json
import sys

sys.path.insert(0, sys.argv[1])
from yt_dlp import YoutubeDL
from yt_dlp.extractor.soundcloud import SoundcloudSearchIE

with YoutubeDL(dict(quiet=True, no_warnings=True, socket_timeout=10,
                    cachedir=sys.argv[2])) as client:
    search = SoundcloudSearchIE(client)
    search.initialize()
    data = search._call_api(search._API_V2_BASE + 'search/playlists', 'sets',
                            query=dict(q=sys.argv[3], limit=12, linked_partitioning=1),
                            headers=search._HEADERS)
    for item in data.get('collection', []):
        print(json.dumps(dict(url=item.get('permalink_url'), title=item.get('title'),
                              uploader=(item.get('user') or {}).get('username'))))
