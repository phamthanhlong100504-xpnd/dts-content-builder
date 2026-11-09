#!/usr/bin/env python3
"""Explicit V6-only Flyway upgrade for the observed legacy baseline1 database."""
import argparse,getpass,hashlib,json,os,re,shutil,subprocess,sys,tempfile,warnings
from pathlib import Path
import xml.etree.ElementTree as ET
KIT=Path(__file__).resolve().parent
SOURCE_ID='dts-simulation-card01-content-bank-v1-20261101'
V6='V6__add_simulation_banks.sql'
V6_SHA='7acab75ef73cc05cfe2231c7767babf3625e3f678fb38e2f5ec10559726d85db'
EXPECTED_TESTS=10
class Stop(Exception):pass
def sha(b):return hashlib.sha256(b).hexdigest()
def tool_manifest():
 m=json.loads((KIT/'manifest.json').read_text())
 for name,h in m['tool_sha256'].items():
  p=KIT/name
  if p.is_symlink() or not p.is_file() or sha(p.read_bytes())!=h:raise Stop('Upgrade tool differs from reviewed files: '+name)
 return m
def tool_fp(m):return sha(json.dumps(m['tool_sha256'],sort_keys=True,separators=(',',':')).encode())
def git(root,*args):
 r=subprocess.run(['git','--no-optional-locks','-C',str(root),*args],capture_output=True)
 if r.returncode:raise Stop('Cannot verify the Git repository context')
 return r.stdout

def repository_state(root):
 state={name:sha(git(root,*args)) for name,args in {
  'Head':('rev-parse','HEAD'),'Branch':('branch','--show-current'),
  'Refs':('for-each-ref','--format=%(refname) %(objectname)'), 'Index':('ls-files','--stage','-z')}.items()}
 for name in ('index','config'):
  p=Path(git(root,'rev-parse','--git-path',name).decode().strip())
  if not p.is_absolute():p=root/p
  state[name]=sha(p.read_bytes()) if p.is_file() else None
 return state

def source_files(root):
 state={}
 for folder in ('src/main','src/test','docs','tools','data/simulations'):
  for p in (root/folder).rglob('*'):
   if any(part in ('build','.gradle','__pycache__') for part in p.relative_to(root).parts):continue
   if p.is_symlink():raise Stop('Symlink source paths are not supported')
   if p.is_file():state[p.relative_to(root).as_posix()]=sha(p.read_bytes())
 for name in ('build.gradle','.gitattributes','gradlew','gradlew.bat','gradle/wrapper/gradle-wrapper.jar','gradle/wrapper/gradle-wrapper.properties'):
  p=root/name
  if p.is_symlink():raise Stop('Symlink build paths are not supported')
  state[name]=sha(p.read_bytes()) if p.is_file() else None
 return state

def source(root):
 if Path(git(root,'rev-parse','--show-toplevel').decode().strip()).resolve()!=root:raise Stop('ContentRoot must be the Git repository root')
 p=root/'src/main/resources/db/migration'/V6
 if not p.is_file() or p.is_symlink() or sha(p.read_bytes())!=V6_SHA:raise Stop('Install the exact reviewed V6 migration before database execution')
 before=repository_state(root),source_files(root)
 def unchanged():return before==(repository_state(root),source_files(root))
 return unchanged

def outside(path,root):
 if path==root or root in path.parents or (path/'.git').exists():raise Stop('Keep tool/audit files outside repository')
def run_command(args,cwd,log,env=None):
 with Path(log).open('w',encoding='utf-8') as out:return subprocess.run(args,cwd=cwd,stdout=out,stderr=subprocess.STDOUT,env=env).returncode

def junit(project):
 files=list((project/'build/test-results/test').glob('TEST-com.dts.ops.ContentBankV6UpgradeTest.xml'))
 if len(files)!=1:raise Stop('Upgrade test XML is missing')
 suite=ET.parse(files[0]).getroot();counts={k:int(suite.attrib[k]) for k in ('tests','failures','errors','skipped')}
 passed=counts['tests']>=EXPECTED_TESTS and not any(counts[k] for k in ('failures','errors','skipped'))
 return passed,counts

def prepare(run,root):
 project=run/'project';shutil.copytree(KIT/'tool',project)
 for name in ('gradlew','gradlew.bat','gradle/wrapper/gradle-wrapper.jar','gradle/wrapper/gradle-wrapper.properties'):
  dest=project/name;dest.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(root/name,dest)
 fixtures=project/'src/test/resources/fixtures';fixtures.mkdir(parents=True,exist_ok=True)
 for name in ('V2__init_question_schema.sql','V3__init_chapter_schema.sql','V4__init_learning_program_schema.sql','V5__add_reference_content_tables.sql',V6):shutil.copy2(root/'src/main/resources/db/migration'/name,fixtures/name)
 (project/'src/test/resources/docker-java.properties').write_text('api.version=1.44\n')
 scoped=run/'migration-v6-only';scoped.mkdir();shutil.copy2(root/'src/main/resources/db/migration'/V6,scoped/V6)
 return project,scoped

def wrapper(project):
 return ['cmd.exe','/d','/c',str(project/'gradlew.bat')] if os.name=='nt' else ['sh',str(project/'gradlew')]

def docker_credentials(container):
 if container and not re.fullmatch('[A-Za-z0-9][A-Za-z0-9_.-]{0,127}',container):raise Stop('Invalid container identifier')
 if not container:
  result=subprocess.run(['docker','ps','--filter','publish=5435','--format','{{.Names}}'],capture_output=True,text=True)
  names=[n.strip() for n in result.stdout.splitlines() if n.strip()]
  if result.returncode or len(names)!=1:raise Stop('Select exactly one running Content Builder database container published at port5435')
  container=names[0]
 result=subprocess.run(['docker','inspect',container],capture_output=True,text=True)
 if result.returncode:raise Stop('Cannot inspect the selected local database container')
 try:
  values=json.loads(result.stdout);assert len(values)==1;item=values[0]
  assert item['State']['Running'] is True
  bindings=item['NetworkSettings']['Ports']['5432/tcp']
  assert any(str(b['HostPort'])=='5435' for b in bindings)
  values=dict(e.split('=',1) for e in item['Config'].get('Env',[]) if '=' in e)
 except Exception:raise Stop('Container must be running PostgreSQL with host port5435 bound to container5432') from None
 user=values.get('POSTGRES_USER','postgres');password=values.get('POSTGRES_PASSWORD')
 if not user:raise Stop('Database user is missing')
 if password is None:
  if not sys.stdin.isatty():raise Stop('Run interactively to enter the database password hidden')
  with warnings.catch_warnings():
   warnings.simplefilter('error',getpass.GetPassWarning);password=getpass.getpass('Content Builder PostgreSQL password (hidden): ')
 return container,{'DTS_CONTENT_JDBC_URL':'jdbc:postgresql://127.0.0.1:5435/content-builder','DTS_CONTENT_DB_USER':user,'DTS_CONTENT_DB_PASSWORD':password}

def candidate(path,m):
 if not path:raise Stop('Use CheckAudit from the passing Check run')
 run=Path(path).resolve();r=json.loads((run/'result.json').read_text(encoding='utf-8-sig'))
 if not (r.get('Mode')=='check' and r.get('Passed')is True and r.get('ToolFingerprint')==tool_fp(m)
         and r.get('SourceMigrationSha256')==V6_SHA and r.get('OriginalSourceAndGitUnchanged')is True and r.get('TestGradleExit')==0):raise Stop('Check evidence does not match this upgrade tool/source')
 passed,_=junit(run/'project')
 if not passed:raise Stop('Check XML contains skipped/failed/incomplete tests')
 return run

def java(project):
 p=Path((project/'build/java-executable.txt').read_text(encoding='utf-8-sig').strip())
 if not p.is_absolute() or not p.is_file():raise Stop('Gradle did not resolve an executable JDK21 launcher')
 return str(p)

def main():
 p=argparse.ArgumentParser(description=__doc__);p.add_argument('--root',required=True)
 p.add_argument('--audit-root',required=True);p.add_argument('--mode',choices=['check','migrate'],required=True);p.add_argument('--check-audit');p.add_argument('--container')
 args=p.parse_args();root=Path(args.root).resolve();audit=Path(args.audit_root).resolve()
 outside(audit,root);m=tool_manifest();unchanged=source(root)
 evidence=candidate(args.check_audit,m) if args.mode=='migrate' else None
 audit.mkdir(parents=True,exist_ok=True);run=Path(tempfile.mkdtemp(prefix='content-v6-'+args.mode+'-',dir=audit))
 project,scoped=prepare(run,root)
 result={'Mode':args.mode,'ToolId':m['tool_id'],'ToolFingerprint':tool_fp(m),'SourcePatchId':SOURCE_ID,'SourceMigrationSha256':V6_SHA,
  'Passed':False,'AuditPath':str(run),'MigrationFile':V6,'MigrationFileSha256':V6_SHA,'DatabaseName':'content-builder','HostPort':5435,
  'DatabaseMigrationRequested':args.mode=='migrate','LiveDatabaseExecutionStarted':False,'DatabaseMayHaveChanged':False,
  'SourceFilesChanged':False,'ServicesRestarted':False,'GitMutationsRun':False,'CommitOrPushRun':False,
  'PasswordLogged':False,'CheckAudit':str(evidence) if evidence else None,'RuntimeUiAcceptanceCompleted':False}
 try:
  if args.mode=='check':
   command=wrapper(project)+['--no-daemon','--console=plain','test','writeMigrationClasspath']
   result['TestGradleExit']=run_command(command,project,run/'gradle.log')
   if result['TestGradleExit']!=0:
    try:result['UpgradeTests']=junit(project)[1]
    except Exception:pass
    raise Stop('Upgrade PostgreSQL tests failed; send result.json and gradle.log')
   passed,counts=junit(project);result['UpgradeTests']=counts
   if not passed:raise Stop('Upgrade tests must pass without skips/errors')
  else:
   result['TestGradleExit']=0
   code=run_command(wrapper(project)+['--no-daemon','--console=plain','classes','writeMigrationClasspath'],project,run/'gradle.log')
   if code:raise Stop('Upgrade tool compilation failed before connecting to database')
  cp=(project/'build/runtime-classpath.txt').read_text(encoding='utf-8-sig').strip()
  runtime_java=java(project)
  if not unchanged():raise Stop('Source/Git changed before live database execution')
  container,credentials=docker_credentials(args.container);result['DatabaseContainer']=container
  environment=dict(os.environ);environment.update(credentials);credentials.clear()
  command=[runtime_java,'-cp',cp,'com.dts.ops.ContentBankV6Upgrade',args.mode,'content-builder',str(scoped)]
  result['LiveDatabaseExecutionStarted']=True;result['DatabaseMayHaveChanged']=args.mode=='migrate'
  try:code=run_command(command,run,run/'migration.log',environment)
  finally:
   for name in ('DTS_CONTENT_JDBC_URL','DTS_CONTENT_DB_USER','DTS_CONTENT_DB_PASSWORD'):environment.pop(name,None)
  result['JavaExit']=code;output=(run/'migration.log').read_text(encoding='utf-8',errors='replace')
  rows=[line[len('DTS_CONTENT_V6_RESULT:'):] for line in output.splitlines() if line.startswith('DTS_CONTENT_V6_RESULT:')]
  result['DatabaseResult']=json.loads(rows[-1]) if rows else None
  result['ErrorSummary']=[line for line in output.splitlines() if line.startswith(('DTS_CONTENT_V6_ERROR:','DTS_CONTENT_V6_GUARD:'))][-2:]
  result['Passed']=code==0 and result['DatabaseResult'] is not None and result['DatabaseResult'].get('Passed')is True
  if not result['Passed']:result['Message']='Database verification/upgrade stopped; send result.json and sanitized migration.log'
 except Stop as e:result['Message']=str(e)
 except Exception as e:result['Message']='Upgrade tool stopped; raw upstream details were not logged';result['ErrorType']=type(e).__name__
 result['OriginalSourceAndGitUnchanged']=unchanged();result['Passed']&=result['OriginalSourceAndGitUnchanged']
 result['MigrationLog']=str(run/'migration.log');result['GradleLog']=str(run/'gradle.log')
 (run/'result.json').write_text(json.dumps(result,indent=2)+'\n');print(json.dumps(result,indent=2));return 0 if result['Passed'] else 1
if __name__=='__main__':
 try:raise SystemExit(main())
 except Exception as e:
  print('STOP: '+(str(e) if isinstance(e,Stop) else 'Upgrade preflight failed ('+type(e).__name__+')'),file=sys.stderr);raise SystemExit(1)
