"""Fetches the parts of an Overture Maps release that cover Pakistan. See docs/MAP.md.

Usage, in an empty folder: python3 fetch.py division division_area place segment water ocean land_use
"""
import sys,os,time
import pyarrow.fs as fs, pyarrow.parquet as pq, pyarrow.compute as pc, pyarrow as pa
from concurrent.futures import ThreadPoolExecutor
o=os.environ.get('HTTPS_PROXY')
fs.initialize_s3(fs.S3LogLevel.Off)
s3=fs.S3FileSystem(anonymous=True,region='us-west-2',proxy_options=o)
BOX=60.8,77.9,23.6,37.2       # west, east, south, north of Pakistan
SEA=50.0,82.0,15.0,31.0       # the sea is shown somewhat further out
B='overturemaps-us-west-2/release/2026-12-16.0/'
JOBS={'segment':('theme=transportation/type=segment',['id','geometry','bbox','subtype','class','subclass','names','routes','road_flags','level_rules','speed_limits','connectors','access_restrictions','prohibited_transitions']),
'division':('theme=divisions/type=division',['id','geometry','bbox','country','region','subtype','class','names','population','local_type']),
'division_area':('theme=divisions/type=division_area',['id','geometry','bbox','country','subtype','class','names']),
'place':('theme=places/type=place',['id','geometry','bbox','names','basic_category','taxonomy','sources','confidence','addresses','brand','operating_status']),
'water':('theme=base/type=water',['id','geometry','bbox','subtype','class','names']),
'ocean':('theme=base/type=water',['id','geometry','bbox','subtype']),
'land_use':('theme=base/type=land_use',['id','geometry','bbox','subtype','class','names']),
}
def one(a):
  path,cols,X0,X1,Y0,Y1=a
  for t in range(4):
    try:
      f=pq.ParquetFile(s3.open_input_file(path),pre_buffer=True); m=f.metadata
      names=[m.schema.column(i).path for i in range(m.num_columns)]
      ix={k:names.index('bbox.'+k) for k in('xmin','xmax','ymin','ymax')}
      cols2=[c for c in cols if c in f.schema_arrow.names]
      rg=[]
      for g in range(m.num_row_groups):
        r=m.row_group(g); st={k:r.column(i).statistics for k,i in ix.items()}
        if any(s is None for s in st.values()) or not(st['xmin'].min>X1 or st['xmax'].max<X0 or st['ymin'].min>Y1 or st['ymax'].max<Y0): rg.append(g)
      out=[]
      for g in rg:
        T=f.read_row_group(g,columns=cols2); b=T['bbox'].combine_chunks()
        g2=lambda k:pc.struct_field(b,k)
        k=pc.and_(pc.and_(pc.less(g2('xmin'),X1),pc.greater(g2('xmax'),X0)),pc.and_(pc.less(g2('ymin'),Y1),pc.greater(g2('ymax'),Y0)))
        T=T.filter(k)
        out.append(T.filter(pc.equal(T['subtype'],'ocean')) if Y0<20 else T)
      return pa.concat_tables(out,promote_options='permissive') if out else None
    except Exception as e:
      err=e; time.sleep(2**t)
  raise err
for j in sys.argv[1:]:
  t0=time.time(); d,cols=JOBS[j]
  files=[i.path for i in s3.get_file_info(fs.FileSelector(B+d)) if i.path.endswith('parquet')]
  with ThreadPoolExecutor(12) as ex: R=[r for r in ex.map(one,[(f,cols,*(SEA if j=='ocean' else BOX)) for f in files]) if r is not None and r.num_rows]
  T=pa.concat_tables(R,promote_options='permissive'); pq.write_table(T,j+'.parquet',compression='zstd')
  print(j,T.num_rows,os.path.getsize(j+'.parquet')/1e6,'MB',round(time.time()-t0),'s',flush=True)
