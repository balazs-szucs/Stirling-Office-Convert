ODP outline levels >=2 lost bullets/indent when the base list-style defined fewer levels.

input.odp: 3-level nested outline (L1/L2/L3); per-level styles Default-outline1/2/3 define
bullet chars (●/–/›), indents 0.6/1.2/1.8cm, sizes 32/28/24pt, but the applied base style
only carries level 1.
output.pdf: fixed converter (bullets 1/6 -> 6/6 LO-equal, growing indent). LO.pdf: oracle.
