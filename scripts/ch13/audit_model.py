"""Check the Chapter 13 crosswalk, interface endpoints and identity of the retained XML."""
import csv
import hashlib
import json
import re
import xml.etree.ElementTree as ET
from collections import Counter, defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
XML = ROOT / "docs/innoslate-exports/innoslate-project-814-2026-12-06.xml"
DOCS = ROOT / "docs/ch13"


def read_rows(file):
    with (DOCS / file).open(newline="", encoding="utf-8") as stream:
        return list(csv.DictReader(stream))


def inspect():
    root = ET.parse(XML).getroot()
    entities = {e.findtext("globalId"): e for e in root.findall("./database/entity")}
    by_id = {e.get("id"): e for e in entities.values()}
    by_number = {e.findtext("number"): e for e in entities.values()}
    relations = {r.get("id"): r.findtext("name") for r in root.iter("schemaRelation")}
    outbound = defaultdict(lambda: defaultdict(set))
    dangling = 0
    for edge in root.iter("relationship"):
        source = entities.get(edge.findtext("sourceId"))
        dest = entities.get(edge.findtext("targetId"))
        if source is None or dest is None:
            dangling += 1
            continue
        rel = relations[edge.findtext("schemaRelationId")]
        outbound[source.get("id")][rel].add(dest.get("id"))

    def targets(entity, rel, pattern):
        return sorted(by_id[i].findtext("number") for i in outbound[entity.get("id")][rel]
                      if re.fullmatch(pattern, by_id[i].findtext("number") or ""))

    def direct_sources(entity):
        return targets(entity, "derives", r"SND-.*")

    reqs = sorted(n for n in by_number if n and re.fullmatch(r"SRD-1\.\d+\.\d+", n))
    records = read_rows("consolidated_traceability.csv")
    assert len(reqs) == len(records) == 31
    assert set(reqs) == {r["requirement"] for r in records}
    for row in records:
        srd = by_number[row["requirement"]]
        native = by_number[row["native_number"]]
        assert (row["srd_entity"], row["native_entity"]) == (srd.get("id"), native.get("id"))
        assert native.findtext("name") == srd.findtext("name") == row["name"]
        assert row["need_xml"] == "|".join(direct_sources(srd))
        assert row["native_code_artifacts_xml"] == "|".join(targets(native, "references", r"CODE\..+"))
        for file in row["code_paths"].split("|"):
            assert (ROOT / file).is_file(), file
        assert row["verification_method"] and row["result"] and row["evidence"]
        assert row["need_xml"] or row["need_crosswalk"], row

    interface_rows = read_rows("interface_verification.csv")
    interface_numbers = {"IF%02d" % i for i in range(1, 16)}
    kinds = {"format_type_units", "error_absence_timeout", "latency_volume_capacity", "validation_retry_failure_owner"}
    assert len(interface_rows) == 60
    assert {(r["interface"], r["confirmation"]) for r in interface_rows} == {
        (i, k) for i in interface_numbers for k in kinds
    }
    for row in interface_rows:
        conduit = by_id[row["entity_id"]]
        assert row["interface"] == conduit.findtext("number")
        assert row["endpoints_xml"] == "|".join(targets(conduit, "connects to", r"C\.1\.\d+"))
        assert all(row[f] for f in ("test_id", "input", "expected", "actual", "result", "evidence"))

    diagram = by_id["309955"]
    layout = json.loads(diagram.findtext("./xmlDiagram[@type='LML_I2']/layout"))
    shape_refs = " ".join(v["id"] for v in layout["vertexes"])
    modules = sorted({m for r in records for m in r["module"].split("|")})
    assert modules == ["C.1.%d" % i for i in range(1, 8)]
    return {
        "export": str(XML.relative_to(ROOT)),
        "sha256": hashlib.sha256(XML.read_bytes()).hexdigest(),
        "xml_timestamp": root.get("createdDateTime"),
        "uniqueProjectId": root.findtext("uniqueProjectId"),
        "entities": len(by_id),
        "relationships": len(list(root.iter("relationship"))),
        "unresolved_relationship_endpoints_in_export": dangling,
        "srd_native_name_and_id_pairs": len(records),
        "srd_with_direct_derives_snd": sum(bool(r["need_xml"]) for r in records),
        "srd_without_direct_derives_snd": [r["requirement"] for r in records if not r["need_xml"]],
        "native_leaves_with_explicit_code_artifact_references": sum(bool(r["native_code_artifacts_xml"]) for r in records),
        "allocation_coverage": modules,
        "requirement_results": dict(Counter(r["result"] for r in records)),
        "interfaces_four_confirmations_each": len(interface_numbers),
        "i2_database_id": diagram.get("id"),
        "i2_direct_decomposition": targets(diagram, "decomposed by", r"C\.1\.\d+"),
        "i2_layout_conduits_referenced_in_vertex_ids": sorted(i for i in interface_numbers if by_number[i].findtext("globalId") in shape_refs),
        "int13_entities": sorted(n for n in by_number if n and n.startswith("INT13")),
    }


if __name__ == "__main__":
    print(json.dumps(inspect(), indent=2))
