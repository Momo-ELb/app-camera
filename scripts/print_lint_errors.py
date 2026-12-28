"""Affiche dans le log de la CI les remarques d'Android Lint (rapports XML) : les erreurs en rouge, les autres en clair."""
import pathlib
import sys
import xml.etree.ElementTree as ET

for report in pathlib.Path(sys.argv[1]).rglob("lint-results*.xml"):
    for issue in ET.parse(report).getroot().iter("issue"):
        place = issue.find("location")
        where = f'{place.get("file")}:{place.get("line")}' if place is not None else "?"
        level = "::error::" if issue.get("severity") in ("Error", "Fatal") else "lint "
        print(f'{level}{issue.get("id")} {where} {issue.get("message")}')
