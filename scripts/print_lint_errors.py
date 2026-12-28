"""Affiche dans le log de la CI les erreurs d'Android Lint (rapports XML)."""
import pathlib
import sys
import xml.etree.ElementTree as ET

for report in pathlib.Path(sys.argv[1]).rglob("lint-results*.xml"):
    for issue in ET.parse(report).getroot().iter("issue"):
        if issue.get("severity") in ("Error", "Fatal"):
            place = issue.find("location")
            where = f'{place.get("file")}:{place.get("line")}' if place is not None else "?"
            print(f'::error::{issue.get("id")} {where} {issue.get("message")}')
