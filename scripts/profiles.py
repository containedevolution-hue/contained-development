import json
from pathlib import Path

def generate(root, destination):
    profiles = root / 'vendor/orcaslicer/resources/profiles/Flashforge'
    def resolve(kind, name):
        data = json.loads((profiles / kind / (name + '.json')).read_text(encoding='utf-8-sig'))
        base = resolve(kind, data['inherits']) if 'inherits' in data else {}
        base.update(data)
        return base
    def scalar(value):
        if isinstance(value, list):
            value = value[0] if len(value) == 1 else ','.join(map(str,value))
        try:
            number = float(value)
            return int(number) if number.is_integer() else number
        except (ValueError, TypeError):
            return value
    result = {}
    for nozzle in ('0.25','0.4','0.6','0.8'):
        machine = resolve('machine', 'Flashforge Adventurer 5M Pro ' + nozzle + ' Nozzle')
        process = resolve('process',machine['default_print_profile'])
        for material, profile in {'PLA':'Generic PLA','PLA+':'PLA Pro','PETG':'Generic PETG','ASA':'Generic ASA'}.items():
            name = 'Flashforge ' + profile
            if nozzle == '0.25':
                name += ' @FF AD5M 0.25 Nozzle'
            filament = resolve('filament', name)
            config = {k:scalar(v) for k,v in (machine | process | filament).items() if k not in ('inherits','name','compatible_printers','description','type','from','instantiation','default_filament_profile')}
            config['printable_area'] = ','.join(machine['printable_area'])
            config['first_layer_height'] = scalar(process.get('initial_layer_print_height',process['layer_height']))
            config['use_relative_e_distances'] = bool(int(config.get('use_relative_e_distances',1)))
            config['printer_settings_id'] = machine['name']
            config['print_settings_id'] = process['name']
            config['filament_settings_id'] = filament['name']
            result[nozzle + '/' + material] = config
    destination.write_text(json.dumps(result,separators=(',',':')),encoding='utf-8')

