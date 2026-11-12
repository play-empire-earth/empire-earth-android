"""Original-format selection defaults for fresh packs; no saved games or earned rewards."""
import struct
from pathlib import Path

MANIFEST = Path(__file__).resolve().parents[1] / 'app/src/main/assets/campaigns.tsv'


def defaults(manifest=MANIFEST):
    def word(value):
        return struct.pack('<I', value)

    def string(value):
        data = value.encode('cp1252') + b'\0'
        return word(len(data)) + data

    for row in manifest.read_text().splitlines():
        campaign, checksum, archive_sha, *scenarios = row.split('\t')
        tags = {'Checksum': checksum, 'NumScenariosCompleted': str(len(scenarios) - 1)}
        entries = {}
        for index, scenario in enumerate(scenarios[:-1]):
            tags[f'ScenarioName{index:03}'] = scenario
            tags[f'NumCivPointsAvailable{index:03}'] = '0'
            entries[f'civilizations\\{campaign}.{scenario}.{checksum}.civ'.lower()] = word(8) + b'Tutorial' + word(0)
        properties = word(len(tags)) + b''.join(string(k) + string(v) for k, v in tags.items())
        index_size = sum(len(string(name)) + 12 for name in entries)
        offset = 16 + index_size + len(properties)
        directory = b''
        for name, data in entries.items():
            directory += string(name) + word(offset) + word(offset + len(data) - 1) + word(len(data))
            offset += len(data)
        yield campaign, archive_sha, f'{campaign}{checksum}.ssa', b'rass' + word(1) + word(0) + word(index_size) + directory + properties + b''.join(entries.values())
