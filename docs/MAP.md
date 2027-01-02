# The offline map

`home/src/main/assets/pakistan.map` (42 MB) holds all of Pakistan: roads down to streets, rivers, canals, lakes, parks, railways, 30,000 towns, villages and areas, 8,000 named main roads and about 130,000 places. It is part of the APK, so there is nothing extra to copy to the unit. Raah reads it in place and never connects to the internet.

## Where the data comes from

[Overture Maps](https://overturemaps.org) release 2026-12-16.0, downloaded as data files. No map tiles were downloaded from OpenStreetMap's servers.

| Part | Source | Licence |
|---|---|---|
| Roads, water, parks, towns | © OpenStreetMap contributors, supplied by the Overture Maps Foundation | [ODbL 1.0](https://www.openstreetmap.org/copyright) |
| Places | Meta, Microsoft and others | CDLA Permissive 2.0 |
| Places | AllThePlaces | CC0 |
| Places | Foursquare, Copyright 2024 Foursquare Labs, Inc. | Apache 2.0 |

`pakistan.map` is a changed version of this data (cut to Pakistan, simplified, English names only) and is offered under the ODbL. The credit "© OpenStreetMap contributors, Overture Maps" must stay visible on every map.

## Limits to know

- The place list comes from public sources. Some places are missing, closed, listed twice or in the wrong spot.
- Names without an English form are left out.
- Streets outside Pakistan are not included, so the map is empty across the border.
- Speed limits come from the same volunteers as the roads (`speed_limits` in the Overture data). They are in the closest level only. Known for 95% of the motorways, 98% of the N-5 and N-55, 15% of Lahore's large roads and 4% of residential streets. Limits for one direction or one kind of vehicle, and odd values such as 2, 56 or 200, count as not known. Some are old: Canal Road had 70 in December 2026, when 60 was reported.

## Directions

`home/src/main/assets/roads.map` (86 MB) holds the road network of Pakistan: 2.2 million junctions and 2.8 million pieces of road, from the same Overture release and under the same ODbL terms. Raah reads it in place. The best route is found on the unit, without internet.

How it works: a large computer has worked out shortcuts between important junctions (a contraction hierarchy). A search climbs from both ends over them and looks at a few hundred junctions for any trip in Pakistan. At 172,735 junctions of larger roads every turn has its own cost: left 4 s, right 10 s, a U-turn 30 s, because traffic keeps to the left. `Ways.kt` finds the way, `Route.kt` turns it into instructions, `Guide.kt` follows the car, `Turns.kt` draws, `Talk.kt` speaks.

Checked on 2 January 2027: 120 of 120 random trips took exactly as long as in a complete search (`tools/map/ExactCheck.kt`). On a cloud computer a route took about 2 ms, 26 ms at most. The unit will be slower; the car log notes a route that takes over 100 ms.

Limits to know:

- No live traffic. Times come from the kind of road and its speed limit, and are a guess until compared with real drives.
- One-way streets are mostly in the data, but only 195 turn bans in all of Pakistan. The signs on the road always count.
- Roundabouts are not marked in the data. Raah finds them by their shape (1,004), so some are missing and are told as single turns.
- Only 2 to 3% of small streets have a name.
- The phrases are recorded (`home/src/main/assets/turns.pcm`) with SVOX Pico, Apache 2.0, by `tools/voice/voice.py`. They contain no street names.

## Why no map library

Mapsforge was the library considered. It draws map tiles into bitmaps, needs a separate place file for search and would be Raah's first library. Our own drawing keeps two pictures slightly larger than the screen (about 6 MB together) and at most about 10 MB of roads, and the search takes about 6 MB while it is open. Mapsforge was not built and measured next to it, so this is a judgement and not a measured comparison.

## Refreshing the map

Needs a computer with Python, about 2 GB of free disk and a few minutes. Overture keeps only its latest releases, so first change the date in `tools/map/fetch.py` to a [current release](https://docs.overturemaps.org/release-notes/).

```
pip install pyarrow shapely numpy scipy
mkdir /tmp/map && cd /tmp/map
python3 <repo>/tools/map/fetch.py division division_area place segment water ocean land_use
python3 <repo>/tools/map/build.py /tmp/map <repo>/home/src/main/assets/pakistan.map
```

And the road network, which needs g++ and about 10 GB of memory. `ExactCheck.kt` says how to check the result.

```
python3 <repo>/tools/map/ways.py /tmp/map cut && python3 <repo>/tools/map/ways.py /tmp/map
g++ -O2 -o ways <repo>/tools/map/ways.cpp
./ways roads.bin names.txt <repo>/home/src/main/assets/roads.map
```
