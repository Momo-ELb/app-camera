"""Affiche un rapport de diagnostic : les réponses, puis les mesures de chaque test.

Usage : python3 scripts/print_report.py Diagnostic-camera-….zip [test…]
Avec un ou plusieurs débuts de noms (« raw », « vendor.2 »), seuls ces tests sont affichés, mesures aérées.
"""
import json
import sys
import zipfile


def main():
    with zipfile.ZipFile(sys.argv[1]) as archive:
        report = json.loads(archive.read("rapport.json"))
        files = [f"{entry.filename} ({entry.file_size} octets)" for entry in archive.infolist()]
    wanted = tuple(sys.argv[2:])
    if wanted:
        for record in report["records"]:
            if record["id"].startswith(wanted):
                print(json.dumps(record, ensure_ascii=False, indent=1))
        return
    print(report["phone"], "|", report["stamp"], "|", report["lenses"])
    for finding in report["findings"]:
        print(f'{finding["question"]:<18} {finding["status"]:<8} {finding["answer"]}')
    for record in report["records"]:
        data = json.dumps(record["data"], ensure_ascii=False)
        print(f'- {record["id"]} {record["outcome"]} {record["durationMs"]} ms {record.get("error", "")} {data}')
    print("\n".join(files))


if __name__ == "__main__":
    main()
