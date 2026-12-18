import re,sys
v1=open(sys.argv[1]).read()
stmts=[s.strip() for s in re.split(r';\s*\n',v1) if s.strip() and not s.strip().startswith('--')]
stmts=[re.sub(r'^(--[^\n]*\n)+','',s).strip() for s in stmts]
tables={};seqs=[];owned=[];defaults=[];cons=[]
for s in stmts:
    if s.startswith('CREATE TABLE'):
        name=re.match(r'CREATE TABLE public\.(\w+)',s).group(1)
        body=s[s.index('(')+1:s.rindex(')')]
        parts=[p.strip() for p in re.split(r',\n',body)]
        cols=[p for p in parts if not p.startswith('CONSTRAINT')]
        tables[name]=(s,cols)
    elif s.startswith('CREATE SEQUENCE'): seqs.append(s)
    elif s.startswith('ALTER SEQUENCE') and 'OWNED BY' in s: owned.append(s)
    elif 'SET DEFAULT nextval' in s: defaults.append(s)
    elif s.startswith('ALTER TABLE') and 'ADD CONSTRAINT' in s: cons.append(s)
out=[]
w=out.append
w('''-- V2: bring an EXISTING KilaKitu database up to the V1 schema.
--
-- On a brand-new database V1 has just built everything, so every statement
-- here is a no-op. On the live database (baselined at V1 by Flyway without
-- running it) this adds whatever the older engine never created: missing
-- tables, missing columns, sequences. It never drops or rewrites data.
--
-- NOT NULL columns added to tables that already hold rows get a default
-- (0 / false) so existing rows stay valid. Unique and foreign-key constraints
-- are added only when absent, and skipped with a NOTICE if existing data
-- breaks them (Hibernate validate does not need them; the NOTICE tells you to
-- clean the data). Generated from V1 by the gen script on 19 Sep 2026.

-- The stale one-product-per-classification constraint from the old
-- @OneToOne mapping (see kilakitu-schema-fix.sql). Blocks a second product
-- being saved into the same collection.
DO $$
DECLARE c text;
BEGIN
  FOR c IN SELECT conname FROM pg_constraint
           WHERE conrelid = to_regclass('public.tbl_product')
             AND contype = 'u'
             AND pg_get_constraintdef(oid) = 'UNIQUE (classificationfk)'
  LOOP
    EXECUTE format('ALTER TABLE public.tbl_product DROP CONSTRAINT %I', c);
    RAISE NOTICE 'Dropped stale constraint % on tbl_product', c;
  END LOOP;
END $$;
''')
w('-- Sequences ---------------------------------------------------------------')
for s in seqs: w(s.replace('CREATE SEQUENCE','CREATE SEQUENCE IF NOT EXISTS',1)+';')
w('')
w('-- Tables that do not exist yet ---------------------------------------------')
for n,(s,cols) in tables.items(): w(s.replace('CREATE TABLE','CREATE TABLE IF NOT EXISTS',1)+';\n')
w('-- Columns the older engine never created ------------------------------------')
for n,(s,cols) in tables.items():
    for c in cols:
        m=re.match(r'(\w+) (.+?)( NOT NULL)?$',c)
        col,typ,nn=m.group(1),m.group(2),m.group(3)
        if col=='id': continue
        if nn:
            d={'integer':'0','bigint':'0','boolean':'false','double precision':'0','smallint':'0','real':'0'}.get(typ)
            if d is None: raise SystemExit('no default for '+n+'.'+c)
            w(f'ALTER TABLE public.{n} ADD COLUMN IF NOT EXISTS {col} {typ} NOT NULL DEFAULT {d};')
        else:
            w(f'ALTER TABLE public.{n} ADD COLUMN IF NOT EXISTS {col} {typ};')
w('')
w('-- id defaults and sequence ownership (only where the column has no default) --')
for d in defaults:
    m=re.match(r"ALTER TABLE ONLY public\.(\w+) ALTER COLUMN (\w+) SET DEFAULT nextval\('public\.(\w+)'::regclass\)",d)
    t,c,sq=m.groups()
    w(f'''DO $$ BEGIN
  IF (SELECT column_default IS NULL AND is_identity = 'NO' FROM information_schema.columns
      WHERE table_schema='public' AND table_name='{t}' AND column_name='{c}') THEN
    ALTER TABLE ONLY public.{t} ALTER COLUMN {c} SET DEFAULT nextval('public.{sq}'::regclass);
    ALTER SEQUENCE public.{sq} OWNED BY public.{t}.{c};
  END IF;
END $$;''')
w('')
w('-- Sequences must start above the ids already in use --------------------------')
w('-- (tbl_user_seq / tbl_token_seq are Hibernate pooled sequences, increment 50:')
w('--  the next value hands out the block below it, so max(id) is the right floor.)')
pairs=[]
for d in defaults:
    t,c,sq=re.match(r"ALTER TABLE ONLY public\.(\w+) ALTER COLUMN (\w+) SET DEFAULT nextval\('public\.(\w+)'::regclass\)",d).groups(); pairs.append((sq,t,'1'))
pairs+= [('tbl_user_seq','tbl_user','50'),('tbl_token_seq','tbl_token','50')]
for sq,t,inc in pairs:
    w(f"ALTER SEQUENCE public.{sq} INCREMENT BY {inc};")
    w(f"SELECT setval('public.{sq}', m) FROM (SELECT MAX(id) AS m FROM public.{t}) x WHERE m IS NOT NULL AND m > (SELECT last_value FROM public.{sq});")
w('')
w('-- Primary keys, unique and foreign keys, only when absent ---------------------')
for s in cons:
    m=re.match(r'ALTER TABLE ONLY public\.(\w+)\s+ADD CONSTRAINT (\w+) (.+)$',s,re.S)
    t,name,defn=m.groups()
    defn=' '.join(defn.split())
    if defn.startswith('PRIMARY KEY'):
        cond=f"NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.{t}'::regclass AND contype='p')"
    else:
        cond=f"NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.{t}'::regclass AND pg_get_constraintdef(oid) = '{defn.replace('public.','').replace(chr(39),chr(39)*2)}')"
    w(f'''DO $$ BEGIN
  IF {cond} THEN
    ALTER TABLE ONLY public.{t} ADD CONSTRAINT {name} {defn};
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped {name} on {t}: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;''')
print('\n'.join(out))
