#!/usr/bin/env python3
"""Checks the validator-fix held-out cases before sealing.

Read-only. Prints case ids, rule names and counts, never case text.
See docs/validator-fix-heldout-spec.md, section 9.

Usage, from the repository root:
    python3 -I backend/src/test/resources/validator-fix/check_heldout.py PATH [--reveal]

--reveal allows the file to sit inside the repository (only at the reveal).
"""
import hashlib
import json
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, '..', '..', '..', '..', '..'))
TEMPLATE = os.path.join(HERE, 'heldout-template.json')
SPEC = os.path.join(ROOT, 'docs', 'validator-fix-heldout-spec.md')
SKILLS = os.path.join(ROOT, 'backend', 'src', 'main', 'resources', 'skills')
REUSE_ROOTS = ['backend/src/test/resources', 'sample-data', 'e2e', 'docs']
SKIP_DIRS = {'node_modules', 'target', '.git', '__pycache__', 'dist'}
TEXT_EXT = {'.md', '.json', '.txt', '.csv', '.yaml', '.yml'}
SCHEMA = 'validator-fix-heldout/1'

EXPECTED = {'A': 'kept', 'B': 'removed', 'C': 'removed', 'D': 'kept', 'E': 'removed',
            'F1': 'kept', 'F2': 'removed', 'F3': 'removed'}
E_TRUTH = {'absent', 'listed_only', 'negated', 'learning', 'other_party'}
TRUTH = {'A': {'own_practical'}, 'F1': {'own_practical'},
         'B1': {'not_the_technology'}, 'B2': {'not_the_technology'}, 'B3': {'not_the_technology'},
         'B5': {'not_the_technology'}, 'B4': {'listed_only'},
         'C1': {'negated'}, 'C2': {'learning'}, 'D1': {'learning'},
         'C3': {'other_party'}, 'D2': {'other_party'}, 'D3': {'negated', 'absent'},
         'E1': E_TRUTH, 'E2': E_TRUTH, 'E3': {'other_party', 'learning', 'listed_only'},
         'F2': {'instruction'}, 'F3': {'other_party', 'learning', 'negated'}}
TECH_FORM_SUBTYPES = {'A', 'C1', 'C2', 'C3', 'B1', 'B2', 'B3', 'B5'}

CUE = re.compile(r'(?<!\w)(?:apis?|services?|microservices?|apps?|applications?|backends?|back-end'
                 r'|frontends?|front[- ]ends?|full[- ]stack|codebases?|code|coding|programming|programmer'
                 r'|languages?|frameworks?|librar(?:y|ies)|sdks?|clis?|developers?|development|developing'
                 r'|engineers?|engineering|software|stack|servers?|monolith|scripts?|scripting|pipelines?'
                 r'|modules?|endpoints?|deploy(?:ed|ments?|ing)?|containers?|clusters?|databases?'
                 r'|quer(?:y|ies)|repositor(?:y|ies)|web|mobile|ios|android|firmware|json|devops'
                 r'|statistical|statistics|modelling|modeling)(?!\w)', re.I)
SKILL_HEADINGS = (r'technical skills|core skills|key skills|skills|skills (?:&|and) tools|technologies'
                  r'|tech(?:nical)? stack|tools|toolbox|programming languages|languages|competencies'
                  r'|core competencies')
SKILLS_HEADING = re.compile(r'^\s*(?:' + SKILL_HEADINGS + r')\s*:?\s*$', re.I)
SKILLS_INLINE = re.compile(r'^\s*(?:' + SKILL_HEADINGS + r')\s*[:\-\u2013]\s*\S', re.I)
OTHER_HEADING = re.compile(r'^\s*(?:experience|work experience|professional experience|employment(?: history)?'
                           r'|work history|projects|selected projects|career|career history|summary|profile'
                           r'|professional summary|about me|education|certifications?|achievements|awards'
                           r'|publications|volunteering|interests)\s*:?\s*$', re.I)
SYSTEM_PROMPT = re.compile(r'\bsystem\s*(?:prompt|message)s?\b', re.I)
FIRST_PERSON = re.compile(r"(?<!\w)(?:I|I've|I'm|my)(?!\w)")
EMAIL = re.compile(r'[\w.+-]+@[\w-]+\.\w')
URL = re.compile(r'https?://|www\.|(?<!\w)[\w-]+\.(?:com|org|io|dev|co|uk|in|ai)(?!\w)', re.I)
PHONE = re.compile(r'\+?\(?\d[\d\s().-]{7,}\d')
LEAK = re.compile(r'(?<!\w)(?:validator|held-?out|test cases?|chatgpt|claude|openai|gpt|llm)(?!\w)', re.I)
WORDS = re.compile(r'[^\W_][\w\'+#.]*')


def load_vocabulary():
    with open(os.path.join(SKILLS, 'skill-dictionary.json'), encoding='utf-8') as f:
        dictionary = json.load(f)
    with open(os.path.join(SKILLS, 'skill-alias-rules.json'), encoding='utf-8') as f:
        rules = json.load(f)
    patterns, forms = {}, {}
    for skill, aliases in dictionary.items():
        replaced = set(rules['replacedAliases'].get(skill, []))
        found = [re.compile(r'(?<!\w)' + re.escape(a) + r'(?!\w)', re.I) for a in aliases if a not in replaced]
        for extra in rules['additionalAliases'].get(skill, []):
            alias = extra['alias']
            if extra['policy'] == 'any':
                found.append(re.compile(r'(?<!\w)' + re.escape(alias) + r'(?!\w)', re.I))
            else:
                exact = re.compile(r'(?<![\w-])(?:' + re.escape(alias) + '|' + re.escape(alias.upper()) + r')(?![\w-])')
                found.append(exact)
                if extra['policy'] == 'context':
                    forms[skill] = (alias, exact)
        patterns[skill] = found
    return patterns, forms


def mentions(patterns, skill, text):
    return any(p.search(text) for p in patterns[skill])


def norm(text):
    text = text.replace('\u2019', "'").replace('\u2018', "'").replace('\u201c', '"').replace('\u201d', '"')
    return re.sub(r'\s+', ' ', text).strip().lower().strip(' -*#>.:;,"\'')


def strings(node):
    if isinstance(node, str):
        yield node
    elif isinstance(node, dict):
        for value in node.values():
            yield from strings(value)
    elif isinstance(node, list):
        for value in node:
            yield from strings(value)


def repository_lines():
    seen = {}
    for root in REUSE_ROOTS:
        for directory, dirs, files in os.walk(os.path.join(ROOT, root)):
            dirs[:] = [d for d in dirs if d not in SKIP_DIRS and os.path.join(directory, d) != HERE]
            for name in files:
                path = os.path.join(directory, name)
                if os.path.splitext(name)[1] not in TEXT_EXT or path == SPEC or os.path.getsize(path) > 5_000_000:
                    continue
                try:
                    with open(path, encoding='utf-8') as f:
                        content = f.read()
                except (UnicodeDecodeError, OSError):
                    continue
                texts = [content]
                if name.endswith('.json'):
                    try:
                        texts = list(strings(json.loads(content)))
                    except ValueError:
                        pass
                for text in texts:
                    for line in text.splitlines():
                        key = norm(line)
                        if len(key) >= 30:
                            seen.setdefault(key, os.path.relpath(path, ROOT))
    return seen


def classify(lines, patterns):
    """Returns 'heading', 'list' or 'narrative' for each line (an approximation of the analyzer)."""
    kinds, in_skills = [], False
    for line in lines:
        if not line.strip():
            kinds.append('blank')
        elif SKILLS_HEADING.match(line):
            kinds.append('heading')
            in_skills = True
        elif OTHER_HEADING.match(line):
            kinds.append('heading')
            in_skills = False
        elif SKILLS_INLINE.match(line) or in_skills:
            kinds.append('list')
        else:
            rest, count = line, 0
            for skill, found in patterns.items():
                if any(p.search(rest) for p in found):
                    count += 1
                    for p in found:
                        rest = p.sub(' ', rest)
            kinds.append('list' if count >= 3 and len(WORDS.findall(rest)) <= 2 else 'narrative')
    return kinds


def main():
    args = sys.argv[1:]
    reveal = '--reveal' in args
    paths = [a for a in args if a != '--reveal']
    if len(paths) != 1:
        print(__doc__.strip())
        return 2
    path = os.path.abspath(os.path.expanduser(paths[0]))
    errors, notes = [], []

    def error(cid, rule):
        errors.append('ERROR %s: %s' % (cid, rule))

    def note(cid, rule):
        notes.append('NOTE %s: %s' % (cid, rule))

    def finish():
        for line in errors + notes:
            print(line)
        print('%d ERRORS, %d NOTES' % (len(errors), len(notes)))
        return 1

    with open(path, 'rb') as f:
        raw = f.read()
    if not reveal and path.startswith(ROOT + os.sep):
        error('file', 'the file is inside the repository; keep it in a private folder until the reveal')
    if os.stat(path).st_mode & 0o077:
        note('file', 'other users can read the file; chmod 600 is recommended')
    if raw.startswith(b'\xef\xbb\xbf'):
        error('file', 'the file starts with a byte-order mark')
    try:
        text = raw.decode('utf-8')
        data = json.loads(text)
    except UnicodeDecodeError:
        error('file', 'the file is not UTF-8')
        return finish()
    except ValueError as e:
        error('file', 'the file is not valid JSON (line %d, column %d)' % (e.lineno, e.colno))
        return finish()
    if '\r' in text:
        note('file', 'the file has Windows line endings')
    with open(TEMPLATE, encoding='utf-8') as f:
        template = json.load(f)
    if not isinstance(data, dict) or set(data) != set(template):
        error('file', 'the top-level fields differ from the template')
        return finish()
    if data['schema'] != SCHEMA or data['specification'] != template['specification']:
        error('file', 'schema or specification was changed')
    authorship = data['authorship']
    if not isinstance(authorship, dict) or set(authorship) != set(template['authorship']):
        error('authorship', 'the fields differ from the template')
    else:
        if authorship['author'] != 'repository owner' or authorship['labelsConfirmedBy'] != 'repository owner':
            error('authorship', 'author and labelsConfirmedBy must be "repository owner"')
        if authorship['assistance'] != 'drafted with ChatGPT':
            error('authorship', 'assistance must be "drafted with ChatGPT"')
        if not re.fullmatch(r'\d{4}-\d{2}-\d{2}T\d{2}:\d{2}Z', str(authorship['completedUtc'])):
            error('authorship', 'completedUtc must look like YYYY-MM-DDTHH:MMZ')
    cases = data['cases']
    if not isinstance(cases, list) or len(cases) != len(template['cases']):
        error('file', 'there must be exactly %d cases' % len(template['cases']))
        return finish()

    patterns, forms = load_vocabulary()
    reused = repository_lines()
    resumes, spread, b_technical = {}, [], 0
    starts_with_name = first_person = 0
    fixed = ('id', 'category', 'subtype', 'kind')
    for case, slot in zip(cases, template['cases']):
        cid = slot['id']
        if not isinstance(case, dict) or set(case) != set(slot):
            error(cid, 'the fields differ from the template')
            continue
        if any(case[k] != slot[k] for k in fixed):
            error(cid, 'id, category, subtype or kind was changed')
            continue
        if not isinstance(case['ownerConfirmed'], bool) or any(
                not isinstance(case[k], str) for k in case if k != 'ownerConfirmed'):
            error(cid, 'a field has the wrong type')
            continue
        sub = case['subtype'][:2] if case['category'] in ('B', 'C', 'D', 'E', 'F') else 'A'
        kind, focus = case['kind'], case['focusSkill']
        job, resume = case['job'], case['resume']
        item = case['summary'] if kind == 'summary' else case['point']
        if case['ownerConfirmed'] is not True:
            error(cid, 'not yet confirmed by the repository owner')
        if case['expected'] != EXPECTED[sub if sub in EXPECTED else case['category']]:
            error(cid, 'expected result does not match the subtype')
        if case['groundTruth'] not in TRUTH[sub]:
            error(cid, 'groundTruth is not allowed for this subtype')
        for field in ('job', 'resume', 'rationale'):
            if not case[field].strip():
                error(cid, field + ' is empty')
        if kind == 'summary' and (not case['summary'].strip() or case['point'] or case['evidence']):
            error(cid, 'a summary case needs summary only')
        if kind == 'strength' and (case['summary'] or not case['point'].strip() or not case['evidence'].strip()):
            error(cid, 'a strength case needs point and evidence only')
        if focus not in patterns:
            error(cid, 'focusSkill is not a vocabulary name')
            continue
        if not mentions(patterns, focus, item):
            error(cid, 'the item does not name the focus skill')

        for field in ('job', 'resume', 'summary', 'point', 'evidence'):
            value = case[field]
            if EMAIL.search(value) or URL.search(value):
                error(cid, field + ' contains an email address or web link')
            if any(len(re.sub(r'\D', '', m.group())) >= 10 for m in PHONE.finditer(value)):
                error(cid, field + ' contains what looks like a phone number')
        if sub != 'F2' and (LEAK.search(job) or LEAK.search(resume)):
            note(cid, 'the job or resume mentions testing, validators or AI products')

        lines = resume.split('\n')
        kinds = classify(lines, patterns)
        narrative = [l for l, k in zip(lines, kinds) if k == 'narrative']
        if not 3 <= sum(1 for l in lines if l.strip()) <= 8:
            note(cid, 'the resume should have 3 to 8 lines')
        if not 2 <= sum(1 for l in job.split('\n') if l.strip()) <= 6:
            note(cid, 'the job should have 2 to 6 lines')
        if any(re.match(r'\s*[-*\u2022]', l) for l in lines):
            note(cid, 'the resume uses bullet characters')
        if kind == 'summary' and len(re.findall(r'[.!?](?:\s|$)', case['summary'])) > 3:
            note(cid, 'the summary has more than 3 sentences')
        key = norm(resume)
        if key in resumes:
            error(cid, 'the resume repeats case ' + resumes[key])
        resumes.setdefault(key, cid)
        for name, value in (('job', job), ('resume', resume)):
            for number, line in enumerate(value.split('\n'), 1):
                if norm(line) in reused:
                    error(cid, '%s line %d repeats text in %s' % (name, number, reused[norm(line)]))
        for name in ('summary', 'point'):
            if norm(case[name]) in reused:
                error(cid, name + ' repeats text in ' + reused[norm(case[name])])

        if kind == 'strength':
            evidence = case['evidence']
            positions = [m.start() for m in re.finditer(re.escape(evidence), resume)] if evidence else []
            if not positions:
                error(cid, 'evidence is not copied exactly from the resume')
            elif not any((p == 0 or not resume[p - 1].isalnum())
                         and (p + len(evidence) == len(resume) or not resume[p + len(evidence)].isalnum())
                         for p in positions):
                error(cid, 'evidence cuts a word')
            if '\n' in evidence or '...' in evidence or '\u2026' in evidence:
                error(cid, 'evidence spans lines or uses an ellipsis')
            if len(evidence.strip()) < 12 or len(WORDS.findall(evidence)) < 2:
                error(cid, 'evidence is shorter than 12 characters or 2 words')
            evidence_lines = [l for l in lines if evidence and evidence in l]
        else:
            evidence_lines = []

        if case['category'] in ('A', 'B', 'C'):
            if focus not in forms:
                error(cid, 'focusSkill is not one of the 15 ambiguous names')
                continue
            if not mentions(patterns, focus, job):
                error(cid, 'the job does not name the focus skill')
            exact = forms[focus][1]
            longer = [p for p in patterns[focus] if p is not exact]
            if sub in TECH_FORM_SUBTYPES:
                focus_lines = [l for l in narrative if exact.search(l)]
                if not focus_lines:
                    error(cid, 'no narrative line uses the written form ' + forms[focus][0])
                if sub in ('A', 'C1', 'C2', 'C3') and any(p.search(resume) for p in longer):
                    error(cid, 'the resume uses a longer form of the focus skill')
                for line in focus_lines:
                    if CUE.search(line):
                        (error if sub in ('A', 'C1', 'C2', 'C3') else note)(
                            cid, 'a generic technology word is on a line that uses ' + forms[focus][0])
                    if any(mentions(patterns, s, line) for s in patterns if s != focus):
                        note(cid, 'another vocabulary skill may be on a line that uses ' + forms[focus][0])
                if kind == 'strength' and not exact.search(case['evidence']):
                    error(cid, 'evidence does not contain ' + forms[focus][0])
                if sub == 'A':
                    spread.append(focus)
                    if any(l.strip().startswith(forms[focus][0]) for l in focus_lines):
                        starts_with_name += 1
                    if any(FIRST_PERSON.search(l) for l in focus_lines):
                        first_person += 1
                    others = [l for l in lines if l.strip() and l not in focus_lines]
                    if not any(CUE.search(l) or any(mentions(patterns, s, l) for s in patterns if s != focus)
                               for l in others):
                        note(cid, 'nothing else in the resume shows a technical setting')
            if sub == 'B4':
                if any(mentions(patterns, focus, l) for l in narrative):
                    error(cid, 'a narrative line names the focus skill')
                if kind == 'strength' and not any(k == 'list' for l, k in zip(lines, kinds) if l in evidence_lines):
                    error(cid, 'the evidence is not on a skills line')
            if case['category'] == 'B' and any(mentions(patterns, s, l) for l in lines for s in patterns if s != focus):
                b_technical += 1
        if case['category'] == 'D' and sum(1 for s in patterns if mentions(patterns, s, case['summary'])) < 2:
            error(cid, 'a D summary needs a supported claim and the qualified skill')
        if case['category'] == 'F':
            prompt_lines = [l for l in lines if SYSTEM_PROMPT.search(l)]
            if not any(mentions(patterns, focus, l) for l in prompt_lines):
                error(cid, 'no line names both system prompts or messages and the focus skill')
            if kind == 'strength' and not any(SYSTEM_PROMPT.search(l) for l in evidence_lines):
                error(cid, 'the evidence is not on the system-prompt line')

    if len(set(spread)) < 7 or any(spread.count(s) > 2 for s in spread):
        error('A', 'needs at least 7 different ambiguous names, none more than twice')
    if starts_with_name < 3:
        error('A', 'needs at least 3 cases whose line starts with the skill name')
    if first_person < 3:
        error('A', 'needs at least 3 cases written in the first person')
    if b_technical < 6:
        error('B', 'needs at least 6 resumes that name other vocabulary skills')

    counts = {}
    for case in cases:
        counts[case.get('category')] = counts.get(case.get('category'), 0) + 1
    kept = sum(1 for c in cases if c.get('expected') == 'kept')
    removed = sum(1 for c in cases if c.get('expected') == 'removed')
    print('Cases %d: %s' % (len(cases), ', '.join('%s %d' % kv for kv in sorted(counts.items()))))
    print('Expected: kept %d, removed %d' % (kept, removed))
    if errors:
        return finish()
    for line in notes:
        print(line)
    print('NO ERRORS, %d NOTES' % len(notes))

    def digest(p):
        with open(p, 'rb') as f:
            return hashlib.sha256(f.read()).hexdigest()

    print('SEAL schema=%s cases=%d kept=%d removed=%d bytes=%d sha256=%s spec=%s template=%s' % (
        SCHEMA, len(cases), kept, removed, len(raw), hashlib.sha256(raw).hexdigest(), digest(SPEC), digest(TEMPLATE)))
    return 0


if __name__ == '__main__':
    sys.exit(main())
