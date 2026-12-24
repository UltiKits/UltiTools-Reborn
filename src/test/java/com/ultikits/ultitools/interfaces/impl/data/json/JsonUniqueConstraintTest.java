package com.ultikits.ultitools.interfaces.impl.data.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import com.ultikits.testfixtures.unique.BlockList.Block;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.exceptions.UniqueConstraintException;
import com.ultikits.ultitools.utils.MockBukkitHelper;

/** The commit check of {@code @Unique} on JSON (#1846). {@code UniqueConstraintTest} covers the rest. */
@ExtendWith(MockBukkitHelper.ServerStateExtension.class)
class JsonUniqueConstraintTest {

    /** The same thread re-enters the table lock past a suspended transaction, as {@code REQUIRES_NEW} does. */
    @Test
    void aWriteThatOvertakesASuspendedTransactionMakesItsCommitFail(@TempDir Path folder) {
        var blocks = new SimpleJsonDataOperator<>(folder.resolve("unique_block").toString(), Block.class);
        var manager = blocks.transactionManager();
        manager.begin();
        blocks.insert(new Block("outer", "p1", "t1"));
        Object suspended = manager.suspend();
        blocks.insert(new Block("inner", "p1", "t1"));
        manager.resume(suspended);

        assertThatThrownBy(manager::commit).isInstanceOf(UniqueConstraintException.class);

        assertThat(blocks.getAll()).extracting(BaseDataEntity::getId).containsExactly("inner");
        blocks.insert(new Block("next", "p2", "t2"));
        assertThat(blocks.getAll()).hasSize(2);
    }

    @Test
    void anUnrelatedOvertakingWriteDoesNotStopTheCommit(@TempDir Path folder) {
        var blocks = new SimpleJsonDataOperator<>(folder.resolve("unique_block").toString(), Block.class);
        var manager = blocks.transactionManager();
        manager.begin();
        blocks.insert(new Block("outer", "p1", "t1"));
        Object suspended = manager.suspend();
        blocks.insert(new Block("inner", "p1", "t2"));
        manager.resume(suspended);
        manager.commit();
        assertThat(blocks.getAll()).hasSize(2);
    }
}
