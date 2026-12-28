"""Affiche l'essentiel d'un rapport de diagnostic : les réponses, puis chaque test avec sa durée et ses mesures.

Usage : python3 scripts/print_report.py Diagnostic-camera-….zip [test…]
Avec un ou plusieurs noms de tests, leurs mesures sont affichées en entier.
"""
import json
import sys
import zipfile

LONGEST = 260


def main():
    with zipfile.ZipFile(sys.argv[1]) as archive:
        report = json.loads(archive.read("rapport.json"))
        files = [f"{entry.filename} ({entry.file_size} octets)" for entry in archive.infolist()]
    wanted = sys.argv[2:]
    if wanted:
        for record in report["records"]:
            if any(record["id"].startswith(name) for name in wanted):
                print(json.dumps(record, ensure_ascii=False, indent=1))
        return
    print(report["phone"], "|", report["stamp"], "|", report["lenses"])
    for finding in report["findings"]:
        print(f'{finding["question"]:<18} {finding["status"]:<8} {finding["answer"]}')
    for record in report["records"]:
        data = json.dumps(record["data"], ensure_ascii=False)
        print(f'- {record["id"]} {record["outcome"]} {record["durationMs"]} ms {record.get("error", "")} {data[:LONGEST]}')
    print("\n".join(files))


if __name__ == "__main__":
    main()
