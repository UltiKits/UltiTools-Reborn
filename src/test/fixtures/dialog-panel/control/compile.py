"""Compile both shader sets of a controls ZIP the way the clients do. No client or server is started.

python3 -B compile.py <ultitools-dialog-controls-2.zip> <26.3 client.jar> <26.4 or 26.4.1 client.jar>
Needs glslangValidator on PATH.
"""
import json
import re
import subprocess  # Runs only glslangValidator.  # nosec B404
import sys
import tempfile
import zipfile
from pathlib import Path

CORE = 'assets/minecraft/shaders/core/'
INCLUDE = re.compile(r'#include <minecraft:(.*?)>')
# The names each client defines for its text pipelines (RenderPipelines in the client JAR).
TEXT = {
    97: {'gui': ['IS_GUI'], 'gui_grayscale': ['IS_GUI', 'IS_GRAYSCALE'], 'see_through': ['IS_SEE_THROUGH'],
         'see_through_grayscale': ['IS_SEE_THROUGH', 'IS_GRAYSCALE'], 'world': [], 'world_grayscale': ['IS_GRAYSCALE']},
    104: {'gui': [], 'gui_grayscale': ['IS_GRAYSCALE'],
          'world': ['AFFECTED_BY_FOG_AND_LIGHT'], 'world_grayscale': ['AFFECTED_BY_FOG_AND_LIGHT', 'IS_GRAYSCALE']},
}
OIT = {97: ['OIT', 'OIT_WAVELET_RANK 2', 'OIT_COEFF_COUNT 8', 'OIT_COEFF_ATTACHMENT_COUNT 2'],
       104: ['OIT', 'OIT_NUMBER_OF_DEPTH_BINS 8', 'OIT_TRANSMITTANCE_TARGET_COUNT 2']}
STAGES = {'bounds': ['OIT_ALPHA_ONLY', 'OIT_DEPTH_BOUNDS'], 'transmittance': ['OIT_ALPHA_ONLY', 'OIT_TRANSMITTANCE'],
          'accumulate': ['OIT_ACCUMULATE']}


def variants(major):
    text = dict(TEXT[major])
    for name in ('world', 'world_grayscale'):
        for stage, names in STAGES.items():
            text[name + '_' + stage] = TEXT[major][name] + OIT[major] + names
    return {'text': text, 'gui': {'default': []}, 'position_tex_color': {'default': []}}


def source(client, overlay, name, defines):
    def expand(text):
        return INCLUDE.sub(lambda m: expand(client.read('assets/minecraft/shaders/include/' + m[1]).decode()), text)

    text = overlay.get(name) or client.read(CORE + name).decode()
    return expand(text).replace('#version 330', '#version 330' + ''.join('\n#define ' + d for d in defines), 1)


def run(*args, cwd):
    result = subprocess.run(['glslangValidator', *args], cwd=cwd, capture_output=True, text=True)  # Fixed program, no shell.  # nosec B603
    if result.returncode:
        raise SystemExit(result.stdout + result.stderr)
    return result.stdout


def statements(text):
    return re.sub(r'\s', '', text)


# Skips the panel changes in any other projection. Nothing may return before it.
GUARD = 'if(ProjMat[3][3]!=1.0||ProjMat[0][0]<=0.0||!(GameTime<0.0))return;'


def reaches(code, *expected):
    """The statements follow each other in main, with no return before the first one."""
    head, *rest = code.split('voidmain(){', 1)[1].split(expected[0])
    at = [code.find(e) for e in expected]
    return len(rest) == 1 and 'return' not in head and -1 not in at and at == sorted(at)


def check_statements(shader, major, case, vertex, fragment):
    """Known ways to lose a change in a shader that still compiles. This does not run the shader."""
    where = (major, shader, case)
    if shader == 'gui':
        assert reaches(vertex, GUARD, 'vertexColor.rgb=ink[band/4]/255.0;'), where
    elif shader == 'position_tex_color':
        assert reaches(vertex, GUARD, 'bounds=vec4(p,p*p);', 'bodyDistance=min('), where
    elif case.startswith('world'):
        if not case.endswith(('bounds', 'transmittance')):
            assert 'ink=apply_fog(ink,' in fragment, where
    elif case == 'gui':
        assert 'boolcurveFragment(inoutvec4color){vec2uv=texCoord0*256.0;' in fragment, where
        assert 'if(curveFragment(ink)){' in fragment, where
    if major == 104 and shader == 'text' and case.startswith('gui'):
        # See-through world text shares this variant. Only the projection tells it apart.
        assert reaches(vertex, 'motion=ivec2(0,-1);if(ProjMat[3][3]!=1.0)return;motion.y=0;',
                       'if(expandMotion(curveLow))return;'), where
        if case == 'gui':
            assert 'if(motion.y<0)returnfalse;' in fragment, where


def check(client, overlay, major, tmp):
    count = 0
    for shader, cases in variants(major).items():
        for case, defines in cases.items():
            for name, suffix in (('a.vert', '.vsh'), ('a.frag', '.fsh')):
                Path(tmp, name).write_text(source(client, overlay, shader + suffix, defines))
            run('-V', '--auto-map-bindings', '-l', 'a.vert', 'a.frag', cwd=tmp)
            count += 1
            if not overlay:
                continue
            # Compiling is not enough. A client that renames its defines would silently drop the changes.
            vertex, fragment = (run('-E', name, cwd=tmp) for name in ('a.vert', 'a.frag'))
            check_statements(shader, major, case, statements(vertex), statements(fragment))
            if shader == 'text':
                gui = case.startswith(('gui', 'see_through') if major == 104 else 'gui')
                assert ('expandMotion' in vertex) == gui, (major, case, 'vertex')
                assert ('curveFragment' in fragment) == (case == 'gui'), (major, case, 'fragment')
    return count


def main(pack, *clients):
    with zipfile.ZipFile(pack) as archive, tempfile.TemporaryDirectory() as tmp:
        entries = json.loads(archive.read('pack.mcmeta'))['overlays']['entries']
        assert len(entries) == len(clients), 'Pass one client JAR per overlay'
        for path in clients:
            with zipfile.ZipFile(path) as client:
                version = json.loads(client.read('version.json'))
                form = [version['pack_version']['resource_major'], version['pack_version']['resource_minor']]
                directory, = [e['directory'] for e in entries if e['min_format'] <= form <= e['max_format']]
                prefix = directory + '/' + CORE
                overlay = {n[len(prefix):]: archive.read(n).decode() for n in archive.namelist() if n.startswith(prefix)}
                assert len(overlay) == 5
                # The client's own shaders first. They prove that the defines above are the right ones.
                check(client, {}, form[0], tmp)
                print(version['id'], form, directory, check(client, overlay, form[0], tmp), 'programs compiled and linked')


if __name__ == '__main__':
    main(*sys.argv[1:])
