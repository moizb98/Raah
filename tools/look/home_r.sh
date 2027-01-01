cd /tmp/r/m
f(){ t=$1;l=$2;e=$3
python3 ren2.py "{\"view\":\"rear\",\"env\":\"$t\",\"out\":\"/tmp/r/m/hc_$t.png\",\"steer\":4,\"wheel\":\"cover\",\"spp\":32,\"k\":1,\"lamp\":$l,\"exp\":$e,\"plate\":0}" > lh_$t 2>&1
python3 ren2.py "{\"view\":\"rear\",\"env\":\"$t\",\"out\":\"/tmp/r/m/sp_${t}_#.png\",\"steer\":4,\"wheel\":\"cover\",\"spp\":16,\"k\":1,\"lamp\":$l,\"exp\":$e,\"plate\":0,\"border\":[680,430,900,590],\"spins\":12}" > ls2_$t 2>&1; }
bash wel.sh 2 12
f day 0.6 -0.1; f dusk 1.5 0.35; f night 2.2 0.55; echo done > home_r.done
