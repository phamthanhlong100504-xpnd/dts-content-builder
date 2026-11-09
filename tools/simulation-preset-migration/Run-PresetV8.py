#!/usr/bin/env python3
"""Explicit local V8 migration using the exact previously tested external candidate. No Spring startup."""
import argparse,hashlib,json,os,re,subprocess,sys,tempfile
sys.dont_write_bytecode=True
from pathlib import Path
import xml.etree.ElementTree as ET
ID='dts-simulation-card06-content-presets-v1-20261103'
V6='V6__add_simulation_banks.sql';V8='V8__add_simulation_preset_versions.sql'
SHA6='7acab75ef73cc05cfe2231c7767babf3625e3f678fb38e2f5ec10559726d85db'
SHA8='81d39ce54dedbf6c295769fea30508ea263e15646d9b2f304bf389c970fef67b'
V7='V7__add_simulation_guide.sql'
SHA7='a39432ad4fdec4d102a64d4050a9225fdb71a492a569ae902dcd3ddbef77e204'
COUNTS={'ChapterControllerSecurityTest': 11, 'ContentApiAuthorizationTest': 90, 'SimulationControllerTest': 6, 'ExamQuestionBankReadServiceTest': 13, 'ChapterServiceImplTest': 19, 'ContentJwtProviderTest': 21, 'ContentBuilderApplicationTests': 1, 'SimulationBankApiSecurityTest': 34, 'SimulationBankPostgresTest': 7, 'SimulationBankServiceTest': 5, 'SimulationMediaClientTest': 10, 'SimulationSourceAccessTest': 3, 'SimulationSourceCatalogTest': 5, 'GuideContentTest': 31, 'GuideServiceTest': 14, 'GuideApiSecurityTest': 36, 'GuidePostgresTest': 15, 'GuideMigrationToolPostgresTest': 10, 'SimulationPresetCatalogTest': 12, 'SimulationPresetServiceTest': 12, 'SimulationPresetApiSecurityTest': 38, 'SimulationPresetPostgresTest': 16, 'PresetMigrationToolPostgresTest': 8}
class Stop(Exception):pass
def sha(b):return hashlib.sha256(b).hexdigest()
def norm(b):return sha(b.replace(b'\r\n',b'\n'))
def git(root,*args):
 p=subprocess.run(['git','--no-optional-locks','-C',str(root),*args],capture_output=True)
 if p.returncode:raise Stop('Cannot verify Git context')
 return p.stdout
def files(root):
 names={p for folder in ['src/main','src/test','docs','tools'] for p in (root/folder).rglob('*') if p.is_file() and not set(p.relative_to(root).parts)&{'build','target','.gradle','__pycache__'}}
 names.update(root/n for n in ['build.gradle','settings.gradle','.gitattributes','data/simulations/dts-simulation-120-video-v1/simulation-scenarios.json','data/simulations/dts-simulation-120-video-v1/asset-manifest-v2.json','data/simulations/dts-simulation-120-video-v1/simulation-exam-sets.json'])
 for p in sorted(names):
  if p.is_symlink() or any(x.is_symlink() for x in p.parents if x!=root.parent):raise Stop('Symlink source refused')
  if not p.is_file():raise Stop('Required source file missing')
 return sorted(names)
def state(root):
 values={p.relative_to(root).as_posix():sha(p.read_bytes()) for p in files(root)}
 values.update({'git/'+label:sha(git(root,*args)) for label,args in {'head':('rev-parse','HEAD'),'branch':('branch','--show-current'),'refs':('for-each-ref','--format=%(refname) %(objectname)'),'index':('ls-files','--stage','-z')}.items()})
 for name in ['index','config']:
  p=Path(git(root,'rev-parse','--git-path',name).decode().strip());p=p if p.is_absolute() else root/p;values['git/'+name]=sha(p.read_bytes())if p.is_file()else None
 return values
def compiled(root,args):
 audit=Path(args.candidate_audit).resolve();result=json.loads((audit/'result.json').read_text(encoding='utf-8-sig'))
 if not args.expected_payload or not (result.get('Passed')is True and result.get('Candidate')is True and result.get('Suite')=='all' and result.get('GradleExit')==0 and result.get('OriginalSourceAndGitUnchanged')is True and result.get('PatchId')==ID and result.get('PayloadFingerprint')==args.expected_payload):raise Stop('A matching full passing Card06 candidate is required')
 staged=audit/'source'
 for p in files(root):
  # docs and tools are staged too; no source/config rewrite is allowed when reusing compilation.
  q=staged/p.relative_to(root)
  if not q.is_file() or norm(p.read_bytes())!=norm(q.read_bytes()):raise Stop('Compiled candidate source differs: '+p.relative_to(root).as_posix())
 for cls,minimum in COUNTS.items():
  sources=list((staged/'src/test/java').rglob(cls+'.java'))
  if len(sources)!=1:raise Stop('Missing or ambiguous candidate test source')
  canonical=sources[0].relative_to(staged/'src/test/java').with_suffix('').as_posix().replace('/','.')
  p=staged/'build/test-results/test'/('TEST-'+canonical+'.xml')
  if not p.is_file():raise Stop('Candidate test report missing')
  values=ET.parse(p).getroot().attrib
  if int(values.get('tests','0'))<minimum or any(int(values.get(k,'1'))for k in ['errors','failures','skipped']):raise Stop('Candidate tests failed or were skipped')
 if not (staged/'build/classes/java/test/com/dts/content_builder/simulation/PresetMigrationTool.class').is_file():raise Stop('Compiled PresetMigrationTool is missing')
 return staged

def credentials(container):
 if not container:
  r=subprocess.run(['docker','ps','--filter','publish=5435','--format','{{.Names}}'],capture_output=True,text=True);names=r.stdout.splitlines()
  if r.returncode or len(names)!=1:raise Stop('Select one running Content Builder PostgreSQL container at port5435')
  container=names[0].strip()
 if not re.fullmatch('[A-Za-z0-9][A-Za-z0-9_.-]{0,127}',container):raise Stop('Invalid container identifier')
 r=subprocess.run(['docker','inspect',container],capture_output=True,text=True)
 try:
  items=json.loads(r.stdout);assert r.returncode==0 and len(items)==1;item=items[0];assert item['State']['Running'] is True;assert any(str(x['HostPort'])=='5435'for x in item['NetworkSettings']['Ports']['5432/tcp']);env=dict(x.split('=',1)for x in item['Config']['Env']if'='in x)
  assert env.get('POSTGRES_DB')=='content-builder';user=env.get('POSTGRES_USER','postgres');password=env.get('POSTGRES_PASSWORD');assert user and password
 except Exception:raise Stop('Container must match local content-builder PostgreSQL database and port5435; credentials were not logged')from None
 return container,{'DTS_CONTENT_JDBC_URL':'jdbc:postgresql://127.0.0.1:5435/content-builder','DTS_CONTENT_DB_USER':user,'DTS_CONTENT_DB_PASSWORD':password}

def main():
 p=argparse.ArgumentParser(description=__doc__);p.add_argument('--root',required=True);p.add_argument('--mode',choices=['check','migrate'],required=True);p.add_argument('--audit-root',required=True);p.add_argument('--candidate-audit',required=True);p.add_argument('--expected-payload',required=True);p.add_argument('--check-audit');p.add_argument('--container');args=p.parse_args()
 root=Path(args.root).resolve();audit=Path(args.audit_root).resolve()
 if audit==root or root in audit.parents:raise Stop('Audit root must be outside repository')
 if Path(git(root,'rev-parse','--show-toplevel').decode().strip()).resolve()!=root or git(root,'branch','--show-current').decode().strip()!='feat/simulation-content-management':raise Stop('Expected simulation Content Builder repository and branch')
 before=state(root);staged=compiled(root,args)
 for name,expected in [(V6,SHA6),(V7,SHA7),(V8,SHA8)]:
  if norm((root/'src/main/resources/db/migration'/name).read_bytes())!=expected:raise Stop('Migration source differs from reviewed bytes')
 if args.mode=='migrate':
  if not args.check_audit:raise Stop('Run read-only Check and pass its check-audit before migration')
  prior=json.loads((Path(args.check_audit)/'result.json').read_text(encoding='utf-8-sig'))
  if not(prior.get('Mode')=='check' and prior.get('Passed')is True and prior.get('SourcePatchId')==ID and prior.get('PayloadFingerprint')==args.expected_payload and prior.get('MigrationSha256')==SHA8 and prior.get('OriginalSourceAndGitUnchanged')is True):raise Stop('Check evidence does not match this preset migration candidate')
 audit.mkdir(parents=True,exist_ok=True);run=Path(tempfile.mkdtemp(prefix='preset-v8-'+args.mode+'-',dir=audit));scope=run/'migration-v6-v8-only';scope.mkdir()
 for name in [V6,V7,V8]:(scope/name).write_bytes((root/'src/main/resources/db/migration'/name).read_bytes().replace(b'\r\n',b'\n'))
 result=dict(Mode=args.mode,Passed=False,SourcePatchId=ID,PayloadFingerprint=args.expected_payload,MigrationSha256=SHA8,AuditPath=str(run),DatabaseName='content-builder',HostPort=5435,DatabaseMigrationRequested=args.mode=='migrate',LiveDatabaseExecutionStarted=False,DatabaseMayHaveChanged=False,PasswordLogged=False,ServicesRestarted=False,GitMutationsRun=False,CommitOrPushRun=False,RuntimeUiAcceptanceCompleted=False,FullCard06Accepted=False)
 try:
  cp=(staged/'build/preset-runtime-classpath.txt').read_text(encoding='utf-8-sig').strip();java=Path((staged/'build/preset-java-executable.txt').read_text(encoding='utf-8-sig').strip())
  if not cp or not java.is_absolute() or not java.is_file():raise Stop('Candidate Java21/classpath files are missing; rerun matching Check')
  container,values=credentials(args.container);result['DatabaseContainer']=container;env=dict(os.environ);env.update(values);values.clear()
  if before!=state(root):raise Stop('Source/Git changed before database execution')
  result['LiveDatabaseExecutionStarted']=True;result['DatabaseMayHaveChanged']=args.mode=='migrate'
  try:
   with (run/'migration.log').open('w',encoding='utf-8')as log:code=subprocess.run([str(java),'-cp',cp,'com.dts.content_builder.simulation.PresetMigrationTool',args.mode,'content-builder',str(scope)],cwd=run,env=env,stdout=log,stderr=subprocess.STDOUT).returncode
  finally:
   for key in ['DTS_CONTENT_JDBC_URL','DTS_CONTENT_DB_USER','DTS_CONTENT_DB_PASSWORD']:env.pop(key,None)
  result['JavaExit']=code;lines=(run/'migration.log').read_text(encoding='utf-8',errors='replace').splitlines();rows=[x[len('DTS_PRESET_V8_RESULT:'):]for x in lines if x.startswith('DTS_PRESET_V8_RESULT:')];result['DatabaseResult']=json.loads(rows[-1])if rows else None;result['ErrorSummary']=[x for x in lines if x.startswith(('DTS_PRESET_V8_ERROR:','DTS_PRESET_V8_GUARD:'))][-2:];result['Passed']=code==0 and result['DatabaseResult']is not None and result['DatabaseResult'].get('Passed')is True
 except Stop as e:result['Message']=str(e)
 except Exception as e:result['Message']='Migration stopped: '+type(e).__name__+'; sensitive details were not logged'
 finally:
  result['OriginalSourceAndGitUnchanged']=before==state(root);result['Passed']=result['Passed'] and result['OriginalSourceAndGitUnchanged'];result['MigrationLog']=str(run/'migration.log');text=json.dumps(result,indent=2);(run/'result.json').write_text(text+'\n',encoding='utf-8');print(text)
 return 0 if result['Passed']else 1
if __name__=='__main__':
 try:raise SystemExit(main())
 except Stop as e:print('STOP: '+str(e),file=sys.stderr);raise SystemExit(1)
