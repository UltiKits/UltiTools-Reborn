package fixture.externaldata;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;

@Table("private_sibling_entries")
public class SiblingEntry extends BaseDataEntity<String> {
    private static final long serialVersionUID = 1L;

    @Column("label")
    private String label;

    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
    }
}
