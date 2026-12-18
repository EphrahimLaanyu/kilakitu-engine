#!/usr/bin/env python3
"""Compare the LIVE database schema against the JPA entities, all at once.

WHY THIS EXISTS
Hibernate's validate mode reports the first column it disagrees with and then
stops. Fixing that one and rehearsing again finds the second, and so on - and
each rehearsal is a full Maven build against a restored database. This reads
both sides directly and lists every disagreement in one pass.

    python3 schema_vs_entities.py <live-schema.sql> <src/main/java root>
"""
import os, re, sys

# What Hibernate expects in PostgreSQL for each Java type.
EXPECT = {
    "int": {"integer"}, "Integer": {"integer"},
    "long": {"bigint"}, "Long": {"bigint"},
    "short": {"smallint"}, "Short": {"smallint"},
    "boolean": {"boolean"}, "Boolean": {"boolean"},
    "double": {"double precision"}, "Double": {"double precision"},
    "float": {"real"}, "Float": {"real"},
    "String": {"character varying", "text", "character"},
    "BigDecimal": {"numeric"},
    "Timestamp": {"timestamp without time zone", "timestamp with time zone"},
    "LocalDateTime": {"timestamp without time zone"},
    "LocalDate": {"date"},
    "Date": {"date", "timestamp without time zone"},
}
# serial/bigserial are integer/bigint with a default; normalise them.
NORMALISE = {"serial": "integer", "bigserial": "bigint", "smallserial": "smallint"}


def camel_to_snake(name):
    """otpExpiresAt -> otp_expires_at, as Hibernate names it by default."""
    out = re.sub(r'([a-z0-9])([A-Z])', r'\1_\2', name)
    out = re.sub(r'([A-Z]+)([A-Z][a-z])', r'\1_\2', out)
    return out.lower()


def load_schema(path):
    """{table: {column: sql_type}} from a pg_dump --schema-only file."""
    text = open(path, encoding="utf-8", errors="ignore").read()
    tables = {}
    for m in re.finditer(r'CREATE TABLE (?:public\.)?(\w+)\s*\((.*?)\n\);', text, re.S):
        table, body = m.group(1), m.group(2)
        cols = {}
        for line in body.split("\n"):
            line = line.strip().rstrip(",")
            if not line or line.upper().startswith(("CONSTRAINT", "PRIMARY KEY", "UNIQUE", "FOREIGN", "CHECK")):
                continue
            parts = line.split(None, 1)
            if len(parts) < 2:
                continue
            name, rest = parts[0].strip('"'), parts[1].lower()
            rest = re.sub(r'\s+(not null|null)\b.*', '', rest)
            rest = re.sub(r'\s+default\b.*', '', rest)
            rest = re.sub(r'\(\d+(,\s*\d+)?\)', '', rest).strip()
            cols[name.lower()] = NORMALISE.get(rest, rest)
        tables[table.lower()] = cols
    return tables


def load_entities(root):
    """{table: [(java_field, column_name, java_type)]} from @Entity classes."""
    out = {}
    for dirpath, _, files in os.walk(root):
        for fn in files:
            if not fn.endswith(".java"):
                continue
            src = open(os.path.join(dirpath, fn), encoding="utf-8", errors="ignore").read()
            if "@Entity" not in src:
                continue
            tm = re.search(r'@Table\s*\(\s*name\s*=\s*"([^"]+)"', src)
            table = (tm.group(1) if tm else fn[:-5]).lower()
            fields = []
            # Field declarations, carrying any @Column(name=...) above them.
            for fm in re.finditer(
                    r'((?:@[\w.]+(?:\([^)]*\))?\s*)*)'
                    r'private\s+(?:final\s+)?([\w.<>]+)\s+(\w+)\s*;', src):
                annos, jtype, field = fm.group(1), fm.group(2), fm.group(3)
                # An association is not a column. @OneToOne/@ManyToOne map to
                # the join column named in @JoinColumn (userfk), not to a column
                # called "user" - reporting those as missing was noise.
                if any(a in annos for a in ("@Transient", "@OneToMany", "@ManyToMany",
                                            "@OneToOne", "@ManyToOne", "@JoinColumn",
                                            "@Embedded", "@ElementCollection")):
                    continue
                cm = re.search(r'@Column\s*\([^)]*name\s*=\s*"([^"]+)"', annos)
                # Spring Boot's default naming strategy turns camelCase into
                # snake_case: otpExpiresAt -> otp_expires_at. Lower-casing alone
                # produced otpexpiresat, which exists nowhere, so every such
                # field was reported missing. Twelve false alarms from one line.
                column = (cm.group(1) if cm else camel_to_snake(field)).lower()
                # @JdbcTypeCode / columnDefinition tell Hibernate the database
                # type explicitly - a String mapped to jsonb is correct, not a
                # mismatch. Reporting these taught nothing and cost a rehearsal.
                dm = re.search(r'columnDefinition\s*=\s*"([^"]+)"', annos)
                if "@JdbcTypeCode" in annos or dm:
                    declared = (dm.group(1).lower().split("(")[0].strip() if dm else None)
                    fields.append((field, column, "__declared__" + (declared or "")))
                    continue
                fields.append((field, column, jtype.split("<")[0].split(".")[-1]))
            out[table] = fields
    return out


def main():
    schema = load_schema(sys.argv[1])
    entities = load_entities(sys.argv[2])
    problems, unchecked = [], []

    for table, fields in sorted(entities.items()):
        if table not in schema:
            unchecked.append("%s - entity has no matching table in the live schema "
                             "(a migration must create it)" % table)
            continue
        for field, column, jtype in fields:
            if column not in schema[table] and field.lower() in schema[table]:
                column = field.lower()      # the column really is one word
            if column not in schema[table]:
                unchecked.append("%s.%s - column absent from the live schema "
                                 "(a migration must add it)" % (table, column))
                continue
            actual = schema[table][column]
            if jtype.startswith("__declared__"):
                declared = jtype[len("__declared__"):]
                if declared and not actual.startswith(declared):
                    problems.append((table, column, "columnDefinition", actual, declared))
                continue
            expected = EXPECT.get(jtype)
            if expected is None:
                continue                      # an enum or embedded type; skip
            if not any(actual.startswith(e) for e in expected):
                problems.append((table, column, jtype, actual, sorted(expected)[0]))

    print("=== COLUMN TYPE MISMATCHES: %d ===" % len(problems))
    print("    (each one stops the engine starting, one at a time)\n")
    for table, column, jtype, actual, want in problems:
        print("  %s.%s" % (table, column))
        print("      entity says  %-14s -> Hibernate expects  %s" % (jtype, want))
        print("      database has %s\n" % actual)

    print("=== TO BE CREATED BY MIGRATIONS (not errors): %d ===" % len(unchecked))
    for u in unchecked[:40]:
        print("  " + u)
    if len(unchecked) > 40:
        print("  ... and %d more" % (len(unchecked) - 40))
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
