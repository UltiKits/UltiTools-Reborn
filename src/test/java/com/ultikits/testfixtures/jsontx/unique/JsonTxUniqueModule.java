package com.ultikits.testfixtures.jsontx.unique;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.annotations.Unique;

/** A module that declares a unique constraint and never opens the table while it loads. */
@UltiToolsModule(scanBasePackages = "com.ultikits.testfixtures.jsontx.unique")
public class JsonTxUniqueModule extends UltiToolsPlugin {

    @Override
    public boolean registerSelf() {
        return true;
    }

    @Table("jsontx_codes")
    @Unique("code")
    public static class CodeRow extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;

        @Column("code")
        private String code;
    }
}
