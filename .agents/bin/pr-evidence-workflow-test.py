#!/usr/bin/env python3
"""Isolated delivery and approval regressions with synthetic evidence."""
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import struct
import subprocess
import sys
import tempfile
import zlib

root = Path(__file__).resolve().parents[2]
spec=importlib.util.spec_from_file_location('evidence',root/'.agents/bin/pr-evidence.py')
evidence=importlib.util.module_from_spec(spec); spec.loader.exec_module(evidence)
head=subprocess.check_output(['git','-C',str(root),'rev-parse','HEAD'],text=True).strip()
with tempfile.TemporaryDirectory(prefix='mate-evidence-regression-') as temp:
    folder=Path(temp); manifest=folder/'evidence.json'; plan=folder/'plan.md'; media=folder/'fixture.png'
    def chunk(kind,data): return struct.pack('>I',len(data))+kind+data+struct.pack('>I',zlib.crc32(kind+data)&0xffffffff)
    media.write_bytes(b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>IIBBBBB',1,1,8,2,0,0,0))+chunk(b'IDAT',zlib.compress(b'\0\xff\0\0'))+chunk(b'IEND',b''))
    data=dict(issue='MAT-103',head=head,subject_sha256=evidence.subject_digest(root),mode='backend-only',environment='synthetic-regression-only',captured_at='2026-01-01T00:00:00Z',scenario='synthetic regression, not actual review evidence',limitations='one pixel fixture; not product UI',artifacts=[dict(path=str(media),sha256=hashlib.sha256(media.read_bytes()).hexdigest(),url='https://example.test/synthetic')])
    env=dict(os.environ,PYTHONDONTWRITEBYTECODE='1',MATE_WORKFLOW_STATE_DIR=str(folder/'state'),MATE_IMPLEMENTATION_PLAN_FILE=str(plan),MATE_WORKFLOW_BRANCH_NAME='codex/MAT-103-regression',MATE_PR_EVIDENCE_FILE=str(manifest))
    def call(*args,ok=True):
        if args[0] == 'approve':
            metadata = dict(line.split(':', 1) for line in plan.read_text().splitlines() if ':' in line)
            record = dict(authority='owner', actor='synthetic-test-runner', owner_scope_ref='synthetic:owner-scope', scope='isolated regression fixture', non_goals='real user authorization', source_ref='synthetic:direct-decision', reason='exercise delivery gates', validation='synthetic regression', track=metadata['active_track'].strip(), workflow='inspect', target=args[1], label=args[2])
            approval = folder/'approval.json'; approval.write_text(json.dumps(record))
            env['MATE_WORKFLOW_APPROVAL_RECORD'] = str(approval)
        result=subprocess.run([str(root/'.agents/bin/workflow'),*args],env=env,capture_output=True,text=True)
        if (result.returncode==0)!=ok: raise AssertionError((args,result.returncode,result.stdout,result.stderr))
    plan.write_text('linear_issue: MAT-103\nactive_track: MAT-103-regression\nstatus: approved\nreadiness: ready\n')
    call('inspect'); call('approve','commit','fixture')
    call('guard','edit','build/reports/pr-evidence/MAT-103.json')
    call('guard','edit','build/reports/pr-evidence/MAT-104.json',ok=False)
    call('guard','edit','build/reports/pr-evidence/../MAT-103.json',ok=False)
    call('guard','commit','fixture',ok=False)
    manifest.write_text(json.dumps(data)); call('guard','commit','fixture')
    data['subject_sha256']='stale'; manifest.write_text(json.dumps(data)); call('guard','commit','fixture',ok=False)
    data['subject_sha256']=evidence.subject_digest(root); manifest.write_text(json.dumps(data))
    call('harness-maintenance'); call('guard','commit')
    manifest.unlink(); call('guard','commit',ok=False)
    manifest.write_text(json.dumps(data))
    # Capture unavailability is an explicit limitation, not a delivery deadlock.
    log=folder/'alternative.log'; log.write_text('isolated regression alternative result')
    alternative=dict(data, mode='unavailable', unavailable_reason='Synthetic capture-unavailable test', alternative_validation=[dict(command='regression fixture',result='PASS',log_path=str(log),sha256=hashlib.sha256(log.read_bytes()).hexdigest())])
    manifest.write_text(json.dumps(alternative)); call('guard','commit')
    # Tracker-free work retains exact scoped task identity and branch matching.
    task='TASK-20261117-harness-evidence'
    plan.write_text('task_key: '+task+'\nactive_track: '+task+'\nstatus: approved\nreadiness: ready\n')
    env['MATE_WORKFLOW_BRANCH_NAME']='codex/'+task
    call('inspect'); call('approve','commit','fixture')
    call('guard','edit','build/reports/pr-evidence/'+task+'.json')
    call('guard','edit','build/reports/pr-evidence/TASK-20261117-other.json',ok=False)
    alternative['issue']=task; manifest.write_text(json.dumps(alternative)); call('guard','commit','fixture')
    env['MATE_WORKFLOW_BRANCH_NAME']='codex/'+task+'-extra'; call('check',ok=False)
    env['MATE_WORKFLOW_BRANCH_NAME']='codex/TASK-20261117-other'; call('check',ok=False)
    manifest.write_text(json.dumps(data))
    # Old suite retains its tests and gets only isolated synthetic evidence.
    subprocess.run(['bash',str(root/'.agents/bin/workflow-self-test')],env=env,check=True)
subprocess.run([sys.executable,'-B',str(root/'.agents/bin/pr-evidence-test.py')],check=True)
subprocess.run([sys.executable,'-B',str(root/'.agents/bin/approval-record-test.py')],check=True)
print('PR delivery regressions passed: evidence is verified or explicitly unavailable; scoped task IDs work without Linear.')
