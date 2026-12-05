CREATE TABLE simulation_chapter_display_names (
    bank_version VARCHAR(96) NOT NULL,
    chapter_id INTEGER NOT NULL,
    display_name VARCHAR(200) NOT NULL CHECK (btrim(display_name) <> ''),
    PRIMARY KEY (bank_version, chapter_id),
    FOREIGN KEY (bank_version, chapter_id) REFERENCES simulation_chapters(bank_version, chapter_id)
);

CREATE TABLE simulation_scenario_display_names (
    bank_version VARCHAR(96) NOT NULL,
    scenario_id UUID NOT NULL,
    display_name VARCHAR(200) NOT NULL CHECK (btrim(display_name) <> ''),
    PRIMARY KEY (bank_version, scenario_id),
    FOREIGN KEY (bank_version, scenario_id) REFERENCES simulation_scenarios(bank_version, scenario_id)
);
