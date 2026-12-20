"""Generate api-specs/openapi/fraud-api.v1.yaml (Day 5).

The components.schemas section is generated from the protobuf contracts, so it cannot drift from them.
Paths, security, rate limits, examples and error responses are the hand-written data below.
check_openapi.py verifies the result against the routes, the gRPC policies and the protos.

Usage (repository root): pip install grpcio-tools protobuf pyyaml googleapis-common-protos
  python samples/api-contracts/build_openapi.py
"""
import glob, subprocess, sys, tempfile
import yaml
from google.api import annotations_pb2
from google.protobuf import descriptor_pb2
from google.protobuf.descriptor_pb2 import FieldDescriptorProto as F

desc_file = tempfile.NamedTemporaryFile(suffix='.desc', delete=False).name
subprocess.run([sys.executable, '-m', 'grpc_tools.protoc', '-Iapi-specs/protobuf', '--include_imports', '--include_source_info',
                f'--descriptor_set_out={desc_file}', *sorted(glob.glob('api-specs/protobuf/fraud/*/v1/*.proto'))], check=True)
fds = descriptor_pb2.FileDescriptorSet(); fds.ParseFromString(open(desc_file, 'rb').read())
msgs, enums, rpc_doc = {}, {}, {}
field_doc, msg_doc = {}, {}
for f in fds.file:
    pkg = f.package
    src = {tuple(l.path): l for l in f.source_code_info.location}
    def reg(m, prefix, path):
        full = f".{prefix}.{m.name}"
        msgs[full] = m
        loc = src.get(tuple(path))
        if loc: msg_doc[full] = (loc.leading_comments or '').strip()
        for j, fl in enumerate(m.field):
            l = src.get(tuple(path + [2, j]))
            if l:
                t = (l.trailing_comments or l.leading_comments or '').strip().replace('\n', ' ')
                if t: field_doc[(full, fl.name)] = t
        for k, n in enumerate(m.nested_type):
            reg(n, f"{prefix}.{m.name}", path + [3, k])
    for i, m in enumerate(f.message_type): reg(m, pkg, [4, i])
    for i, e in enumerate(f.enum_type): enums[f".{pkg}.{e.name}"] = e
    for si, s in enumerate(f.service):
        for mi, m in enumerate(s.method):
            l = src.get((6, si, 2, mi))
            rpc_doc[f"{pkg}.{s.name}/{m.name}"] = (l.leading_comments or '').strip().replace('\n', ' ') if l else ''

routes = yaml.safe_load(open('configs/gateway/routes.yaml'))
policies = {e['rpc']: e for e in yaml.safe_load(open('configs/grpc/service-policies.yaml'))['rpcs']}
HTTP = routes['common']['grpc_to_http_status']

def short(n): return n.rsplit('.', 1)[-1]
class Flow(dict): pass

WKT = {'.google.protobuf.Timestamp': {'type': 'string', 'format': 'date-time'},
       '.google.protobuf.Struct': {'type': 'object', 'additionalProperties': True}}
SCALAR = {F.TYPE_STRING: {'type': 'string'}, F.TYPE_BOOL: {'type': 'boolean'},
          F.TYPE_INT32: {'type': 'integer', 'format': 'int32'}, F.TYPE_SINT32: {'type': 'integer', 'format': 'int32'},
          F.TYPE_UINT32: {'type': 'integer', 'format': 'int64', 'minimum': 0},
          F.TYPE_INT64: {'type': 'string', 'format': 'int64'}, F.TYPE_UINT64: {'type': 'string', 'format': 'uint64'},
          F.TYPE_DOUBLE: {'type': 'number', 'format': 'double'}, F.TYPE_FLOAT: {'type': 'number', 'format': 'float'},
          F.TYPE_BYTES: {'type': 'string', 'format': 'byte'}}

def one(fl):
    if fl.type == F.TYPE_ENUM: return {'$ref': '#/components/schemas/' + short(fl.type_name)}
    if fl.type == F.TYPE_MESSAGE:
        if fl.type_name in WKT: return dict(WKT[fl.type_name])
        return {'$ref': '#/components/schemas/' + short(fl.type_name)}
    return dict(SCALAR[fl.type])

def field_schema(full, fl):
    if fl.type == F.TYPE_MESSAGE and fl.type_name in msgs and msgs[fl.type_name].options.map_entry:
        s = {'type': 'object', 'additionalProperties': one(msgs[fl.type_name].field[1])}
    else:
        s = one(fl)
        if fl.label == F.LABEL_REPEATED: s = {'type': 'array', 'items': Flow(s)}
    d = field_doc.get((full, fl.name))
    if d: s['description'] = d
    return s

BODY_REQ = {'fraud.services.v1.TransactionIngestionService/SubmitTransaction': '.fraud.services.v1.SubmitTransactionRequest',
            'fraud.services.v1.CaseService/DecideCase': '.fraud.services.v1.DecideCaseRequest',
            'fraud.services.v1.RuleManagementService/CreateRule': '.fraud.services.v1.CreateRuleRequest'}
REQUIRED = {'SubmitTransactionRequest': ['channelReference', 'amount', 'channel', 'merchant', 'transactionTime', 'market'],
            'DecideCaseRequest': ['disposition', 'justification', 'expectedVersion'],
            'CreateRuleRequest': ['definition']}
EXCLUDE = {'DecideCaseRequest': ['caseId']}

# method table
methods = {}
for f in fds.file:
    if f.package != 'fraud.services.v1': continue
    for s in f.service:
        for m in s.method:
            if m.options.HasExtension(annotations_pb2.http):
                rule = m.options.Extensions[annotations_pb2.http]; verb = rule.WhichOneof('pattern')
                methods[f"fraud.services.v1.{s.name}/{m.name}"] = dict(name=m.name, inp=m.input_type, out=m.output_type, verb=verb, path=getattr(rule, verb), body=rule.body)

# closure of schemas
need_msgs, need_enums = [], []
def visit(full):
    if full in need_msgs or full in WKT: return
    m = msgs[full]
    if m.options.map_entry: return
    need_msgs.append(full)
    for fl in m.field: visit_field(fl)
def visit_field(fl):
    if fl.type == F.TYPE_MESSAGE:
        if fl.type_name in msgs and msgs[fl.type_name].options.map_entry:
            vf = msgs[fl.type_name].field[1]
            if vf.type == F.TYPE_ENUM and vf.type_name not in need_enums: need_enums.append(vf.type_name)
        else: visit(fl.type_name)
    elif fl.type == F.TYPE_ENUM and fl.type_name not in need_enums: need_enums.append(fl.type_name)
for rpc, mt in methods.items():
    visit(mt['out'])
    if rpc in BODY_REQ: visit(mt['inp'])
    else:
        for fl in msgs[mt['inp']].field: visit_field(fl)

schemas = {}
top = [short(mt['out']) for mt in methods.values()] + [short(v) for v in BODY_REQ.values()]
order = list(dict.fromkeys(top)) + sorted(short(n) for n in need_msgs if short(n) not in top)
by_short = {short(n): n for n in need_msgs}
for name in order:
    full = by_short[name]; m = msgs[full]; props = {}
    for fl in m.field:
        if fl.json_name in EXCLUDE.get(name, []): continue
        props[fl.json_name] = field_schema(full, fl)
    sch = {'type': 'object'}
    d = msg_doc.get(full)
    if d: sch['description'] = d.replace('\n', ' ')
    sch['properties'] = props
    if name in REQUIRED: sch['required'] = REQUIRED[name]
    if name == 'SubmitTransactionRequest':
        sch['oneOf'] = [Flow({'required': ['networkToken']}), Flow({'required': ['pan']})]
    sch['x-proto-message'] = full[1:]
    if name in EXCLUDE: sch['x-proto-exclude'] = EXCLUDE[name]
    schemas[name] = sch
for en in sorted(need_enums, key=short):
    e = enums[en]
    schemas[short(en)] = {'type': 'string', 'enum': [v.name for v in e.value if not v.name.endswith('_UNSPECIFIED')], 'x-proto-enum': en[1:]}
schemas['ErrorResponse'] = {'type': 'object', 'required': ['code', 'message'],
    'description': 'google.rpc.Status as JSON. code is the gRPC status code.',
    'properties': {'code': Flow({'type': 'integer', 'format': 'int32', 'description': 'gRPC status code, for example 3 for INVALID_ARGUMENT'}),
                   'message': Flow({'type': 'string'}),
                   'details': {'type': 'array', 'items': Flow({'type': 'object', 'additionalProperties': True, 'description': 'Typed detail with an @type field, for example google.rpc.ErrorInfo or google.rpc.BadRequest'})}}}

# ---- hand-written parts ----
def hdr(desc, typ='string'): return {'description': desc, 'schema': Flow({'type': typ})}
HEADERS = {'XCorrelationId': hdr('Correlation id; echoed from the request or generated by the gateway.'),
           'XRateLimitLimit': hdr('Requests allowed in the current window.', 'integer'),
           'XRateLimitRemaining': hdr('Requests remaining in the current window.', 'integer'),
           'XRateLimitReset': hdr('Seconds until the window resets.', 'integer'),
           'RetryAfter': hdr('Seconds to wait before retrying.', 'integer')}
def err_example(code, msg, extra=None):
    ex = {'code': code, 'message': msg}
    if extra: ex['details'] = extra
    return {'value': ex}
RESP = {
 400: ('BadRequest', 'Invalid argument or failed precondition (gRPC INVALID_ARGUMENT, FAILED_PRECONDITION).',
       err_example(3, 'amount.amountMinor must be greater than zero', [{'@type': 'type.googleapis.com/google.rpc.BadRequest', 'fieldViolations': [{'field': 'amount.amountMinor', 'description': 'must be greater than zero'}]}])),
 401: ('Unauthenticated', 'Missing or invalid credentials (UNAUTHENTICATED).', err_example(16, 'token expired')),
 403: ('PermissionDenied', 'Authenticated but not allowed (PERMISSION_DENIED).', err_example(7, 'scope risk:explain is required when includeExplanation is true')),
 404: ('NotFound', 'Resource not found (NOT_FOUND).', err_example(5, 'transaction not found')),
 409: ('Conflict', 'Already exists or version conflict (ALREADY_EXISTS, ABORTED).', err_example(10, 'case changed since it was read; reload and retry with the new version')),
 429: ('TooManyRequests', 'Rate limit exceeded (RESOURCE_EXHAUSTED).', err_example(8, 'rate limit exceeded for client')),
 500: ('InternalError', 'Unexpected server error (INTERNAL).', err_example(13, 'internal error')),
 503: ('Unavailable', 'Service or dependency unavailable (UNAVAILABLE). Safe to retry with the same channelReference.', err_example(14, 'decision service unavailable')),
 504: ('GatewayTimeout', 'Deadline exceeded (DEADLINE_EXCEEDED).', err_example(4, 'deadline exceeded')),
}
components_responses = {}
for status, (name, desc, ex) in RESP.items():
    h = {'X-Correlation-ID': {'$ref': '#/components/headers/XCorrelationId'}}
    if status == 429:
        h.update({'Retry-After': {'$ref': '#/components/headers/RetryAfter'}, 'X-RateLimit-Limit': {'$ref': '#/components/headers/XRateLimitLimit'},
                  'X-RateLimit-Remaining': {'$ref': '#/components/headers/XRateLimitRemaining'}, 'X-RateLimit-Reset': {'$ref': '#/components/headers/XRateLimitReset'}})
    components_responses[name] = {'description': desc, 'headers': h,
        'content': {'application/json': {'schema': {'$ref': '#/components/schemas/ErrorResponse'}, 'examples': {name: ex}}}}
def resp_ref(status): return {'$ref': '#/components/responses/' + RESP[status][0]}

ok_headers = {'X-Correlation-ID': {'$ref': '#/components/headers/XCorrelationId'}, 'X-RateLimit-Limit': {'$ref': '#/components/headers/XRateLimitLimit'},
              'X-RateLimit-Remaining': {'$ref': '#/components/headers/XRateLimitRemaining'}, 'X-RateLimit-Reset': {'$ref': '#/components/headers/XRateLimitReset'}}

T = '2026-11-30T10:15:30Z'
HASH_A = 'cc1881fa81ac3492474b10407703190689aec0021501ccf05fdc7bf2c0158bf2'
HASH_B = '3958135e8f64bb1de2d30a1737a1150a680901df05490bc022679bcb80c7d406'
EXPL = {'header': {'eventId': '118f7bfc3b9f9f9418ce3b61e2c27f53', 'eventType': 'risk_decision_made', 'occurredAt': T, 'producer': 'risk-scoring', 'producerVersion': '0.1.0',
                   'traceId': '4bf92f3577b34da6a3ce929d0e0e4736', 'correlationId': '7d2f4c0e-3b1a-4f7e-9c55-1d0a2b3c4d5e', 'market': 'IN'},
        'transactionId': '7d2f4c0e-3b1a-4f7e-9c55-1d0a2b3c4d5e', 'cardNumberHash': HASH_A, 'riskScore': 628, 'action': 'DECISION_ACTION_MANUAL_REVIEW',
        'strategy': 'AGGREGATION_STRATEGY_WEIGHTED_LINEAR',
        'contributions': [{'engine': 'ENGINE_RULES', 'score': 520, 'weight': 0.4, 'weightedContribution': 208, 'available': True},
                          {'engine': 'ENGINE_ML', 'score': 640, 'weight': 0.3, 'weightedContribution': 192, 'available': True},
                          {'engine': 'ENGINE_GRAPH', 'score': 760, 'weight': 0.3, 'weightedContribution': 228, 'available': True}],
        'reasonCodes': ['VELOCITY_BURST', 'NEW_DEVICE_HIGH_AMOUNT', 'DEVICE_LINKED_TO_FRAUD'], 'thresholdProfileId': 'IN-ECOM-PLATINUM-v3', 'market': 'IN',
        'channel': 'CHANNEL_ECOMMERCE', 'cardProduct': 'PLATINUM',
        'triggeredRules': [{'ruleId': 'VEL-001', 'ruleVersion': 3, 'ruleName': 'More than 5 transactions in 10 minutes', 'triggered': True, 'severity': 'SEVERITY_HIGH',
                            'action': 'RULE_ACTION_TYPE_SCORE_ADJUST', 'scoreDelta': 250, 'matchedValues': {'txn_count_10m': '6'}, 'evalMicros': 310},
                           {'ruleId': 'DEV-001', 'ruleVersion': 2, 'ruleName': 'New device with amount far above average', 'triggered': True, 'severity': 'SEVERITY_HIGH',
                            'action': 'RULE_ACTION_TYPE_STEP_UP_AUTH', 'scoreDelta': 270, 'matchedValues': {'is_new_device': 'true', 'amount_zscore_90d': '4.8'}, 'evalMicros': 280}],
        'topFeatures': [{'featureName': 'amount_zscore_90d', 'featureValue': '4.8', 'contribution': 0.21}, {'featureName': 'is_new_device', 'featureValue': 'true', 'contribution': 0.17},
                        {'featureName': 'txn_count_10m', 'featureValue': '6', 'contribution': 0.14}, {'featureName': 'is_vpn', 'featureValue': 'true', 'contribution': 0.08},
                        {'featureName': 'mcc_first_time', 'featureValue': 'true', 'contribution': 0.05}],
        'graphRelationships': [{'fromType': 'Card', 'relationship': 'SHARED_DEVICE', 'toType': 'Card', 'toRefHash': HASH_B}], 'hopsToKnownFraud': 2, 'communitySuspicionScore': 0.71,
        'modelVersion': '12', 'ruleSetVersion': '2026-11-29.4', 'decisionLatencyMicros': 41000, 'decidedAt': T,
        'explanationText': 'Score 628 of 1000, manual review. Weighted linear: rules 520 (weight 0.40), ML 640 (0.30), graph 760 (0.30). Rules VEL-001 and DEV-001 triggered. Top ML features: amount_zscore_90d, is_new_device, txn_count_10m. The card is two hops from a confirmed-fraud card through a shared device.'}
CASE = {'caseId': 'CASE-10031', 'status': 'CASE_STATUS_ASSIGNED', 'priority': 'CASE_PRIORITY_HIGH', 'assigneeId': 'u-3310', 'transactionId': '7d2f4c0e-3b1a-4f7e-9c55-1d0a2b3c4d5e',
        'cardMasked': '524181******4417', 'amount': {'amountMinor': '8500000', 'currency': 'INR'}, 'merchantName': 'ExampleElectronics', 'riskScore': 628,
        'action': 'DECISION_ACTION_MANUAL_REVIEW', 'createdAt': T, 'slaDueAt': '2026-11-30T14:15:30Z', 'version': '3'}
RULE = {'ruleId': 'VEL-001', 'version': 1, 'name': 'More than 5 transactions in 10 minutes', 'category': 'velocity', 'severity': 'SEVERITY_HIGH', 'status': 'RULE_STATUS_DRAFT',
        'author': 'u-2291', 'effectiveDate': '2026-12-01T00:00:00Z', 'updatedAt': T}

def ex(value, summary=None):
    return {'summary': summary, 'value': value} if summary else {'value': value}
def ok(desc, schema, examples):
    return {'description': desc, 'headers': ok_headers, 'content': {'application/json': {'schema': {'$ref': '#/components/schemas/' + schema}, 'examples': examples}}}
def qparam(name, schema, desc, required=False):
    return {'name': name, 'in': 'query', 'required': required, 'description': desc, 'schema': schema}
def arr(ref): return {'type': 'array', 'items': Flow({'$ref': '#/components/schemas/' + ref})}
PAGE = lambda: [qparam('pageSize', {'type': 'integer', 'minimum': 1, 'maximum': 200, 'default': 50}, 'Page size, default 50, maximum 200.'),
                qparam('pageToken', {'type': 'string'}, 'Token from nextPageToken of the previous page.')]
OPS = {}
LIMITS, MESH = (yaml.safe_load(open(f'configs/{f}.yaml')) for f in ('gateway/rate-limits', 'security/mesh'))
def per_minute(rate):
    count, window = rate.split('/')
    return int(count) * {'s': 60, 'min': 1}[window]
def rate_of(rpc):
    e = LIMITS['endpoints'][next(r['id'] for r in yaml.safe_load(open('configs/gateway/routes.yaml'))['routes'] if r['grpc'] == rpc)]
    clients = {c.replace('-', '_'): per_minute(v[e['kind']]) for c, v in LIMITS['contracts'].items() if e['kind'] in v} if e['kind'] == 'submit' or 'GetRiskScore' in rpc else {}
    return {'unit': 'requests per minute', **({'per_client_rpm': clients} if clients else {}), **({'per_user_rpm': per_minute(e['per_person'])} if 'per_person' in e else {}), 'basis': 'docs/05-apis/rate-limiting.md'}

def op(path, method, rpc, tag, summary, security, params=None, body=None, responses=None, extra=None):
    mt = methods[rpc]
    o = {'operationId': mt['name'], 'tags': [tag], 'summary': summary, 'description': rpc_doc.get(rpc, ''),
         'x-grpc-method': rpc, 'x-rate-limit': rate_of(rpc), 'security': security}
    if extra: o.update(extra)
    if params: o['parameters'] = params
    if body: o['requestBody'] = body
    r = {'200': responses}
    for code in sorted({int(HTTP[c]) for c in policies[rpc]['errors']}): r[str(code)] = resp_ref(code)
    o['responses'] = r
    OPS.setdefault(path, {})[method] = o

op('/api/v1/transactions', 'post', 'fraud.services.v1.TransactionIngestionService/SubmitTransaction', 'Transactions', 'Submit a transaction for a fraud decision',
   [{'oauth2': ['transactions:submit']}, {'apiKeyLegacy': []}],
   body={'required': True, 'content': {'application/json': {'schema': {'$ref': '#/components/schemas/SubmitTransactionRequest'}, 'examples': {
       'ecommerce_network_token': ex({'channelReference': 'PSP-88172', 'networkToken': 'tok_9f2c71ab', 'amount': {'amountMinor': '8500000', 'currency': 'INR'}, 'channel': 'CHANNEL_ECOMMERCE',
            'entryMode': 'ENTRY_MODE_ONLINE', 'merchant': {'merchantId': 'M-90412', 'name': 'ExampleElectronics', 'mcc': '5732', 'country': 'IN', 'city': 'Pune'},
            'transactionTime': '2026-11-30T10:15:29Z', 'market': 'IN', 'isCardOnFile': False, 'deviceFingerprintId': 'fp-7c2a91', 'ipAddress': '203.0.113.7'}, 'Tokenised e-commerce purchase')}}}},
   responses=ok('Decision returned. Fields with default values are omitted in the JSON.', 'SubmitTransactionResponse', {
       'manual_review': ex({'transactionId': '7d2f4c0e-3b1a-4f7e-9c55-1d0a2b3c4d5e', 'action': 'DECISION_ACTION_MANUAL_REVIEW', 'riskScore': 628, 'decidedAt': T}, 'Client holds risk:read'),
       'approve_replay': ex({'transactionId': '1c5e8a04-6f0d-4b52-8f0e-2a7d9a1b6c33', 'action': 'DECISION_ACTION_AUTO_APPROVE', 'decidedAt': T, 'idempotentReplay': True}, 'Repeat of an earlier submission')}),
   extra={'x-idempotency': 'channelReference is unique per client. Repeating it returns the stored decision with idempotentReplay true. The gateway never retries this POST.'})
op('/api/v1/transactions/{transaction_id}/risk-score', 'get', 'fraud.services.v1.DecisionQueryService/GetRiskScore', 'Transactions', 'Get the risk score of a transaction',
   [{'oauth2': ['risk:read']}, {'oidc': ['risk:read']}],
   params=[{'name': 'transaction_id', 'in': 'path', 'required': True, 'description': 'Transaction id returned by the submission.', 'schema': Flow({'type': 'string', 'format': 'uuid'})},
           qparam('includeExplanation', {'type': 'boolean', 'default': False}, 'Include the full decision explanation. Requires scope risk:explain.')],
   responses=ok('Risk score and action.', 'GetRiskScoreResponse', {'summary_only': ex({'transactionId': '7d2f4c0e-3b1a-4f7e-9c55-1d0a2b3c4d5e', 'riskScore': 628, 'action': 'DECISION_ACTION_MANUAL_REVIEW', 'decidedAt': T}),
       'with_explanation': ex({'transactionId': '7d2f4c0e-3b1a-4f7e-9c55-1d0a2b3c4d5e', 'riskScore': 628, 'action': 'DECISION_ACTION_MANUAL_REVIEW', 'decidedAt': T, 'explanation': EXPL}, 'includeExplanation=true with risk:explain')}),
   extra={'x-extra-scope-when': {'query': 'includeExplanation=true', 'scope': 'risk:explain'}})
op('/api/v1/cases', 'get', 'fraud.services.v1.CaseService/ListCases', 'Cases', 'List fraud cases',
   [{'oidc': ['cases:read']}],
   params=PAGE() + [qparam('status', arr('CaseStatus'), 'Filter by status. Repeat the parameter for several values.'), qparam('priority', arr('CasePriority'), 'Filter by priority.'),
                    qparam('assigneeId', {'type': 'string'}, 'Filter by assignee.'), qparam('createdAfter', {'type': 'string', 'format': 'date-time'}, 'Created at or after.'),
                    qparam('createdBefore', {'type': 'string', 'format': 'date-time'}, 'Created before.')],
   responses=ok('A page of cases.', 'ListCasesResponse', {'page': ex({'cases': [CASE], 'nextPageToken': 'eyJvIjo1MH0'})}))
op('/api/v1/cases/{case_id}/decision', 'put', 'fraud.services.v1.CaseService/DecideCase', 'Cases', 'Record the analyst decision on a case',
   [{'oidc': ['cases:decide']}],
   params=[{'name': 'case_id', 'in': 'path', 'required': True, 'description': 'Case id.', 'schema': Flow({'type': 'string'})}],
   body={'required': True, 'content': {'application/json': {'schema': {'$ref': '#/components/schemas/DecideCaseRequest'}, 'examples': {
       'false_positive': ex({'disposition': 'CASE_DISPOSITION_FALSE_POSITIVE', 'justification': 'Customer confirmed the purchase by phone', 'expectedVersion': '3'})}}}},
   responses=ok('The updated case.', 'DecideCaseResponse', {'resolved': ex({'case': {**CASE, 'status': 'CASE_STATUS_RESOLVED', 'disposition': 'CASE_DISPOSITION_FALSE_POSITIVE', 'version': '4'}})}),
   extra={'x-concurrency': 'expectedVersion must equal the case version last read, otherwise 409 (ABORTED).'})
op('/api/v1/rules', 'get', 'fraud.services.v1.RuleManagementService/ListRules', 'Rules', 'List fraud detection rules',
   [{'oidc': ['rules:read']}],
   params=PAGE() + [qparam('category', {'type': 'string'}, 'Filter by category, for example velocity.'), qparam('status', arr('RuleStatus'), 'Filter by lifecycle status.'),
                    qparam('severity', {'$ref': '#/components/schemas/Severity'}, 'Filter by severity.')],
   responses=ok('A page of rules.', 'ListRulesResponse', {'page': ex({'rules': [RULE], 'nextPageToken': ''})}))
op('/api/v1/rules', 'post', 'fraud.services.v1.RuleManagementService/CreateRule', 'Rules', 'Create a rule in draft',
   [{'oidc': ['rules:write']}],
   body={'required': True, 'content': {'application/json': {'schema': {'$ref': '#/components/schemas/CreateRuleRequest'}, 'examples': {
       'velocity_rule': ex({'definition': {'ruleId': 'VEL-001', 'name': 'More than 5 transactions in 10 minutes', 'category': 'velocity', 'severity': 'high', 'scope': 'cardholder',
                                           'condition': {'field': 'transactions', 'operator': 'gt', 'value': 5, 'temporalWindow': {'aggregate': 'count', 'duration': '10m'}}, 'action': {'type': 'flag'}},
                            'comment': 'Initial version. Illustrative definition; the schema is fixed on Day 7.'})}}}},
   responses=ok('The created draft rule.', 'CreateRuleResponse', {'draft': ex({'rule': RULE, 'warnings': []})}))
op('/api/v1/dashboard/metrics', 'get', 'fraud.services.v1.DashboardService/GetDashboardMetrics', 'Dashboard', 'Get aggregated dashboard statistics',
   [{'oidc': ['dashboard:read']}],
   params=[qparam('view', {'$ref': '#/components/schemas/DashboardView'}, 'Which read model to return.', True),
           qparam('startTime', {'type': 'string', 'format': 'date-time'}, 'Start of the period.'), qparam('endTime', {'type': 'string', 'format': 'date-time'}, 'End of the period.'),
           qparam('granularity', {'$ref': '#/components/schemas/Granularity'}, 'Bucket size.'), qparam('market', {'type': 'string'}, 'Optional market filter.'),
           qparam('channel', {'$ref': '#/components/schemas/Channel'}, 'Optional channel filter.')],
   responses=ok('Metrics for the requested view. Check asOf for freshness.', 'GetDashboardMetricsResponse', {'fraud_statistics': ex({'view': 'DASHBOARD_VIEW_FRAUD_STATISTICS', 'asOf': T, 'fraudStatistics': {'buckets': [
       {'bucketStart': '2026-11-30T09:00:00Z', 'market': 'IN', 'channel': 'CHANNEL_ECOMMERCE', 'processed': '41800', 'approved': '40950', 'stepUp': '610', 'manualReview': '95', 'declined': '145'},
       {'bucketStart': '2026-11-30T10:00:00Z', 'market': 'IN', 'channel': 'CHANNEL_ECOMMERCE', 'processed': '43120', 'approved': '42210', 'stepUp': '640', 'manualReview': '102', 'declined': '168'}]}})}))

spec = {
 'openapi': '3.0.3',
 'info': {'title': 'ShieldPay Fraud Detection API', 'version': '1.0.0',
          'description': ('External REST API of the real-time fraud detection platform, served by the API gateway and transcoded to gRPC (docs/adr/ADR-006).\n\n'
                          'Conventions:\n- JSON follows the proto3 mapping: lowerCamelCase names, 64-bit integers as strings, enums as their names, timestamps as RFC 3339.\n'
                          '- Fields with default values (0, false, empty) are omitted from responses; treat a missing field as its default.\n'
                          '- Errors are google.rpc.Status JSON with a gRPC status code. Every response carries X-Correlation-ID.\n'
                          '- Versioning: additive changes stay in /api/v1/. A breaking change creates /api/v2/ and v1 is kept during a migration window.\n'
                          '- Rate limits are shown per operation in requests per minute (x-rate-limit) and counted over one second for machines and one minute for people. See docs/05-apis/rate-limiting.md.\n'
                          '- Authentication and roles: docs/05-apis/auth.md.')},
 'servers': [{'url': 'https://' + MESH['istio']['ingress_host'], 'description': 'Placeholder host'}],
 'tags': [{'name': 'Transactions'}, {'name': 'Cases'}, {'name': 'Rules'}, {'name': 'Dashboard'}],
 'paths': OPS,
 'components': {
   'securitySchemes': {
     'oauth2': {'type': 'oauth2', 'description': 'Machine clients (acquirers, issuer systems). Access tokens are JWTs signed with RS256.',
                'flows': {'clientCredentials': {'tokenUrl': MESH['istio']['jwt']['issuer'] + 'oauth2/token', 'scopes': {
                    'transactions:submit': 'Submit transactions', 'risk:read': 'Read risk scores', 'risk:explain': 'Read decision explanations'}}}},
     'oidc': {'type': 'openIdConnect', 'openIdConnectUrl': MESH['istio']['jwt']['issuer'] + '.well-known/openid-configuration',
              'description': 'People (analysts, rule managers, viewers) sign in with OpenID Connect, authorisation code with PKCE. Scopes: cases:read, cases:decide, rules:read, rules:write, dashboard:read, risk:read, risk:explain. Tokens are JWTs signed with RS256.'},
     'apiKeyLegacy': {'type': 'apiKey', 'in': 'header', 'name': 'X-API-Key', 'description': 'Legacy integrations only, on POST /api/v1/transactions. Bound to a client, scope and IP allowlist.'}},
   'headers': HEADERS, 'responses': components_responses, 'schemas': schemas}}


class FD(dict): pass
class FL(list): pass
def deep(o):
    if isinstance(o, dict): return FD({k: deep(v) for k, v in o.items()})
    if isinstance(o, list): return FL([deep(v) for v in o])
    return o
class D(yaml.SafeDumper): pass
D.add_representer(FD, lambda d, x: d.represent_mapping('tag:yaml.org,2002:map', dict(x), flow_style=True))
D.add_representer(FL, lambda d, x: d.represent_sequence('tag:yaml.org,2002:seq', list(x), flow_style=True))
D.add_representer(Flow, lambda d, x: d.represent_mapping('tag:yaml.org,2002:map', dict(x), flow_style=True))
D.add_representer(str, lambda d, s: d.represent_scalar('tag:yaml.org,2002:str', s, style='|') if '\n' in s else d.represent_scalar('tag:yaml.org,2002:str', s))

def compact_examples(ex_map):
    for e in ex_map.values():
        e['value'] = deep(e['value'])
def compact_content(c):
    for mt in c.values():
        if 'examples' in mt: compact_examples(mt['examples'])
        if 'schema' in mt: mt['schema'] = deep(mt['schema'])
for path, ms in OPS.items():
    for method, o in ms.items():
        o['x-rate-limit'] = deep(o['x-rate-limit']); o['security'] = deep(o['security'])
        if 'x-extra-scope-when' in o: o['x-extra-scope-when'] = deep(o['x-extra-scope-when'])
        if 'parameters' in o: o['parameters'] = [deep(p) for p in o['parameters']]
        if 'requestBody' in o: compact_content(o['requestBody']['content'])
        r = o['responses']
        for code, v in list(r.items()):
            if code == '200':
                v['headers'] = deep(v['headers']); compact_content(v['content'])
            else: r[code] = deep(v)
for name, sch in schemas.items():
    if 'properties' in sch: sch['properties'] = {k: deep(v) for k, v in sch['properties'].items()}
    if 'enum' in sch: sch['enum'] = deep(sch['enum'])
    if 'required' in sch: sch['required'] = deep(sch['required'])
    if 'oneOf' in sch: sch['oneOf'] = deep(sch['oneOf'])
    if 'x-proto-exclude' in sch: sch['x-proto-exclude'] = deep(sch['x-proto-exclude'])
for name, rsp in components_responses.items():
    rsp['headers'] = deep(rsp['headers']); compact_content(rsp['content'])
spec['components']['headers'] = {k: deep(v) for k, v in HEADERS.items()}
text = yaml.dump(spec, Dumper=D, sort_keys=False, width=100000, allow_unicode=True)
open('api-specs/openapi/fraud-api.v1.yaml', 'w').write(text)
print('written', len(text.splitlines()), 'lines;', len(schemas), 'schemas;', sum(len(v) for v in OPS.values()), 'operations')