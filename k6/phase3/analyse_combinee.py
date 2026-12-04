"""Analyse les bruts k6/SQL d'un essai combiné local sans inventer de données."""
import json
import re
import statistics
import math
from pathlib import Path
import argparse


def p95(values):
    return sorted(values)[math.ceil(.95*len(values))-1] if values else None


def analyse(folder, business):
    summary=json.loads((folder/'summary.json').read_text())
    metrics=summary['metrics']
    records=[]
    # Les lignes console k6 contiennent une chaîne JSON échappée.
    for line in (folder/'k6.log').read_text(encoding='utf-8').splitlines():
        if 'P3_COMBINED ' in line:
            match=re.search(r'msg=(".*?") source=',line)
            if match:
                msg=json.loads(match.group(1))
                records.append(json.loads(msg.split('P3_COMBINED ',1)[1]))
    if len(records)!=5:raise ValueError('Cinq soumissions attendues')
    def val(name,key):return metrics.get(name,{}).get('values',{}).get(key)
    accepted=sum(r['httpStatus']==(201 if r['variant']=='A' else 202) for r in records)
    expected=summary['configuration']['rate']*summary['configuration']['seconds']
    data={'configuration':summary['configuration'],'http_admission_ms_median':statistics.median(r['httpMs'] for r in records),
          'http_admission_p95_ms':p95([r['httpMs'] for r in records]),'http_orders_accepted':accepted,
          'http_orders_status':[r['httpStatus'] for r in records],
          'consultations_expected':expected,'consultations_observed':val('combine_operations{scenario:consultations}','count'),
          'consultation_drone_p95_ms':val('combine_http_ms{consultation:drone}','p(95)'),
          'consultation_suivi_p95_ms':val('combine_http_ms{consultation:suivi}','p(95)'),
          'b2b_error_rate':val('combine_erreurs','rate'),'dropped_iterations':val('dropped_iterations','count'),
          'k6_exit_code':int((folder/'exit-code.txt').read_text()),'business':business}
    data['consultations_difference']=data['consultations_observed']-expected
    samples=[json.loads(l) for l in (folder/'resources.jsonl').read_text().splitlines() if l.strip()]
    data['resource_samples']=len(samples)
    data['peak_container_cpu_percent']=max((float(s['CPUPerc'].rstrip('%')) for s in samples),default=None)
    return data


def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('folder',type=Path)
    p.add_argument('--business',type=Path,required=True);p.add_argument('--output',type=Path,required=True)
    a=p.parse_args();r=analyse(a.folder,json.loads(a.business.read_text()))
    with a.output.open('x',encoding='utf-8') as f:json.dump(r,f,indent=2,ensure_ascii=False,allow_nan=False)


if __name__=='__main__':main()
