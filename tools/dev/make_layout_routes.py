"""Writes layout.routes.json: every web screen and every reachable state, for tools/gates/layout_gate.mjs."""
import json
import pathlib

R = '/?fake=1&device=available&seed=ready'
E1 = 'add two pot lights in the hall, client supplies fixtures, adds one day'
CLAUSE = ('Changes to the work must be agreed in writing and signed before the work starts. '
          'The contractor will give notice of any extra cost within 5 days of the request.')


def btn(name, nth=0):
    return {'click': f'role=button[name="{name}"] >> nth={nth}'}


def draft(ask, query=R):
    return [btn('New extra'), {'waitFor': 'textarea'}, {'fill': ['textarea', ask]}, btn('Draft the extra'),
            {'waitFor': '.lineitem, .banner'}, {'wait': 400}]


SIGN_DRAW = ("(()=>{const c=document.querySelector('.sigbox canvas');const r=c.getBoundingClientRect();"
             "const ev=(t,x,y)=>c.dispatchEvent(new PointerEvent(t,{bubbles:true,pointerId:1,"
             "clientX:r.left+x*r.width,clientY:r.top+y*r.height}));"
             "ev('pointerdown',0.1,0.6);for(let i=1;i<=12;i++)ev('pointermove',0.1+i*0.065,i%2?0.3:0.7);"
             "ev('pointerup',0.9,0.6);})()")
NEXT = "[...document.querySelectorAll('button')].find(b=>b.textContent.trim()==='Next')?.click()"
DECLARE = {'click': 'role=checkbox[name="The work has not started."]'}
TO_SIGN = draft(E1) + [btn('Check the details'), btn('These details are right'), btn('Get it signed'), {'waitFor': '.sigbox'}]
SIGNED = TO_SIGN + [DECLARE, {'eval': SIGN_DRAW}, {'wait': 200}, {'click': 'role=button[name="Sign"] >> nth=0'},
                    {'waitFor': '.stamp'}, {'wait': 700}]
JOB = [{'click': 'role=button[name=/Whitfield basement/] >> nth=0'}, {'wait': 300}]
ORDER1 = JOB + [{'click': 'role=button[name=/Change order 1/] >> nth=0'}, {'waitFor': '.stamp'}]
ORDER1_MENU = {'click': '.page >> role=button[name="Change order 1"]'}
EMPTY_SETUP = [{'fill': ['role=textbox[name="Business name"]', 'Birch Line Builds']},
               {'fill': ['role=textbox[name="Carpentry"]', '72']}, btn('Save and start'), btn('Continue')]
NO_MODEL = '/?fake=1&device=unavailable&seed=ready'
ASK_E1 = [btn('New extra'), {'fill': ['textarea', E1]}, btn('Draft the extra'), {'waitFor': '.sheet'}]


def go(hash_):
    return {'eval': f"location.hash='{hash_}'"}


routes = [
    ('tour', '/?fake=1#/tour', []),
    ('tour last card', '/?fake=1#/tour', [{'eval': NEXT}, {'wait': 150}, {'eval': NEXT}, {'wait': 150}]),
    ('setup', '/?fake=1&seed=setup#/setup', []),
    ('setup no signal', '/?fake=1&seed=setup&net=0#/setup', []),
    ('model gate ready', R + '#/gate', []),
    ('model gate can download', '/?fake=1&device=downloadable&seed=ready#/gate', []),
    ('model gate missing', NO_MODEL + '#/gate', []),
    ('home', R + '#/home', []),
    ('home no signal', R + '&net=0#/home', []),
    ('home empty', '/?fake=1&seed=setup#/setup', EMPTY_SETUP + [{'waitFor': '.empty'}]),
    ('new job', R + '#/job/new', []),
    ('new job error', R + '#/job/new', [btn('Save'), {'waitFor': '.err'}]),
    ('job', R + '#/home', JOB),
    ('job menu', R + '#/home', JOB + [{'click': 'role=button[name="Edit job"] >> nth=0'}, {'waitFor': '.sheet'}]),
    ('job export sheet', R + '#/home', JOB + [btn('Export'), {'waitFor': '.sheet'}]),
    ('job edit', R + '#/home', JOB + [{'click': 'role=button[name="Edit job"] >> nth=0'},
                                      {'click': '.sheet >> role=button[name="Edit job"]'},
                                      {'waitFor': 'role=textbox[name="Job name"]'}]),
    ('ask', R + '#/home', [btn('New extra'), {'waitFor': 'textarea'}]),
    ('ask no signal no model', NO_MODEL + '&net=0#/home', ASK_E1),
    ('preview sheet', NO_MODEL + '#/home', ASK_E1),
    ('preview sheet edit', NO_MODEL + '#/home', ASK_E1 + [btn('Edit words')]),
    ('card loading', R + '&slow=60000#/home', [btn('New extra'), {'fill': ['textarea', E1]}, btn('Draft the extra'),
                                               {'waitFor': '.skeleton'}]),
    ('card E1', R + '#/home', draft(E1)),
    ('card quota out', NO_MODEL + '&quota=1#/home', [btn('New extra'), {'fill': ['textarea', E1]}, btn('Draft the extra'),
                                                     {'waitFor': '.banner, .sheet'}, {'wait': 400}]),
    ('card nothing found', R + '#/home', draft('fix it up nice')),
    ('card needs hours', R + '#/home', draft('install a heated towel rail in the bathroom')),
    ('card details sheet', R + '#/home', draft(E1) + [btn('Check the details'), {'waitFor': '.sheet'}]),
    ('card menu', R + '#/home', draft(E1) + [{'click': 'role=button[name="Delete draft"] >> nth=0'}, {'waitFor': '.sheet'}]),
    ('card source sheet', R + '#/home', draft(E1) + [{'click': '[data-testid=source-chip] >> nth=0'}, {'waitFor': '.sheet'}]),
    ('card edit note', R + '#/home', draft(E1) + [{'click': 'role=button[name="Change For the client"]'},
                                                  {'waitFor': '.card textarea'}]),
    ('card client said no', R + '#/home', draft(E1) + [btn('Client said no'), {'waitFor': '.sheet'}]),
    ('line edit', R + '#/home', draft(E1) + [{'click': '.lineitem button >> nth=0'}, {'waitFor': 'role=textbox[name="Work"]'}]),
    ('line new', R + '#/home', draft(E1) + [btn('Add a line'), {'waitFor': 'role=textbox[name="Work"]'}]),
    ('line new with material', R + '#/home', draft(E1) + [btn('Add a line'), btn('Add material')]),
    ('line errors', R + '#/home', draft(E1) + [btn('Add a line'), btn('Done'), {'waitFor': '.err'}]),
    ('sign', R + '#/home', TO_SIGN),
    ('sign ready', R + '#/home', TO_SIGN + [DECLARE, {'eval': SIGN_DRAW}, {'wait': 200}]),
    ('signed', R + '#/home', SIGNED),
    ('signed extra', R + '#/home', ORDER1),
    ('signed extra verified', R + '#/home', ORDER1 + [btn('Verify'), {'wait': 300}]),
    ('signed extra menu', R + '#/home', ORDER1 + [ORDER1_MENU, {'waitFor': '.sheet'}]),
    ('void sheet', R + '#/home', ORDER1 + [ORDER1_MENU, btn('Void this extra'), {'waitFor': '.sheet input'}]),
    ('refused extra', R + '#/home', JOB + [{'click': 'role=button[name=/Change order 2/] >> nth=0'}, {'wait': 300}]),
    ('price book', R + '#/book', []),
    ('price book search', R + '#/book', [{'fill': ['role=textbox[name="Search"]', 'pot']}, {'wait': 200}]),
    ('price book empty', '/?fake=1&seed=setup#/setup', EMPTY_SETUP[:2] + [{'click': 'role=checkbox[name="Start with a starter price book"]'}] + EMPTY_SETUP[2:] + [go('#/book'), {'waitFor': '.empty'}]),
    ('item new', R + '#/book/new', []),
    ('item new material', R + '#/book/new', [btn('Material')]),
    ('item errors', R + '#/book/new', [{'fill': ['role=textbox[name="Materials for one"]', 'abc']}, btn('Save'), {'waitFor': '.err'}]),
    ('item edit', R + '#/book', [{'click': '.rowcard, td a >> nth=0'}, {'wait': 200}]),
    ('rates', R + '#/rates', []),
    ('rates error', R + '#/rates', [{'fill': ['role=textbox[name="Tax"s]', '99']}, btn('Save'), {'waitFor': '.err'}]),
    ('clause empty', R + '#/clause', []),
    ('clause read', R + '#/clause', [{'fill': ['textarea', CLAUSE]}, btn('Read my clause'), {'wait': 800}]),
    ('settings', R + '#/settings', []),
    ('models', R + '#/models', []),
    ('models quota out', R + '&quota=1#/models', []),
    ('models age prompt', R + '#/models', [{'click': 'role=switch'}, {'wait': 100}, {'click': 'role=switch'}, {'waitFor': '.sheet'}]),
    ('account', R + '#/account', []),
    ('account no signal', R + '&net=0#/account', []),
    ('what goes up', R + '#/wgu', []),
    ('what goes up sync', R + '#/wgu', [{'click': 'role=tab[name="Account sync"]'}]),
    ('what goes up waiting', R + '&net=0#/home', draft('move the outlet by the door') + [go('#/wgu'), {'wait': 300}]),
    ('ledger', R + '#/ledger', []),
    ('ledger after a draft', R + '#/home', draft(E1) + [go('#/ledger'), {'wait': 300}]),
    ('ledger runs sheet', R + '#/home', draft(E1) + [go('#/ledger'), {'click': 'tbody tr >> nth=1'}, {'waitFor': '.sheet'}]),
    ('delete', R + '#/delete', []),
    ('delete no signal', R + '&net=0#/delete', []),
    ('delete confirm', R + '#/delete', [btn('Delete everything'), {'waitFor': '.sheet'}]),
    ('about', R + '#/about', []),
]

out = {
    'serve': {'command': 'npm --prefix web run preview -- --host 127.0.0.1 --port 4180 --strictPort', 'url': 'http://127.0.0.1:4180'},
    'playwrightFrom': 'web',
    'waitFor': '#app > *',
    'routes': [{'name': n, 'path': p, **({'steps': s} if s else {})} for n, p, s in routes],
    # The page behind an open sheet is inert (a modal): it cannot be clicked or focused, so it is not measured.
    'ignore': ['[inert]'],
}
root = pathlib.Path(__file__).resolve().parents[2]
(root / 'layout.routes.json').write_text(json.dumps(out, indent=2) + '\n', encoding='utf-8', newline='\n')
print(len(routes), 'routes')
