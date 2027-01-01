# The Yaris and the road for the home screen. The welcome pictures come from wel.sh.
cd /tmp/r/m
for a in "day 0.6 -0.1" "dusk 1.5 0.35" "night 2.2 0.55"; do set -- $a
python3 /tmp/r/p/env2.py "{\"tod\":\"$1\",\"do\":[\"plate\"],\"spp\":64}" >/tmp/lp_$1 2>&1
python3 ren2.py "{\"view\":\"rear\",\"env\":\"$1\",\"out\":\"/tmp/r/m/hc_$1.png\",\"steer\":-1.5,\"wheel\":\"cover\",\"spp\":48,\"k\":1,\"lamp\":$2,\"exp\":$3,\"plate\":0}" >/tmp/lc_$1 2>&1
done; echo done >/tmp/drive.done
