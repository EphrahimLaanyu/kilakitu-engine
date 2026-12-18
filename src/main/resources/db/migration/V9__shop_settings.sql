-- V9: somewhere for the shop's own settings to live.
--
-- THE PROBLEM
-- The admin's Settings page shows four switches - Email, SMS, Message and In
-- App notifications - and a Change Password form. The switches have no
-- ngModel, no click handler and no endpoint behind them. They are decoration.
-- Flipping one changes nothing and saves nothing, and the page gives no hint of
-- that, so anyone would reasonably believe they had turned SMS off.
--
-- There is also nowhere to put the things a shop genuinely needs to set: the
-- business name on receipts, the number customers call, and the stock level at
-- which the dashboard should start warning. That last one was hard-coded at 5.
--
-- WHY KEY AND VALUE RATHER THAN A COLUMN EACH
-- A settings table with a column per setting needs a migration every time the
-- shop wants to configure one more thing. Keys and values need none. The cost
-- is that everything is text, so the service parses and validates on the way
-- out - which it must do anyway, because these arrive from a web form.

CREATE TABLE IF NOT EXISTS public.tbl_setting (
    skey       character varying(60)  NOT NULL,
    svalue     character varying(500),
    updatedat  timestamp(6) without time zone,
    updatedby  character varying(150),
    CONSTRAINT tbl_setting_pkey PRIMARY KEY (skey)
);

-- Seeded so the page has something to show on first load, and so a missing row
-- never has to mean "off" - which would silently disable notifications the
-- moment a key was spelled differently somewhere.
INSERT INTO tbl_setting (skey, svalue, updatedat, updatedby) VALUES
    ('shop.name',              'KilaKitu',            now(), 'migration'),
    ('shop.phone',             '',                    now(), 'migration'),
    ('shop.email',             '',                    now(), 'migration'),
    ('shop.address',           '',                    now(), 'migration'),
    -- The dashboard's "low stock" line reads this instead of the 5 that was
    -- written into the code.
    ('stock.low_threshold',    '5',                   now(), 'migration'),
    ('notify.order.sms',       'true',                now(), 'migration'),
    ('notify.order.email',     'true',                now(), 'migration'),
    ('notify.lowstock.email',  'false',               now(), 'migration')
ON CONFLICT (skey) DO NOTHING;
