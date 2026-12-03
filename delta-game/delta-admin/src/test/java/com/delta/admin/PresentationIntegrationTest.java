package com.delta.admin;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.delta.common.exception.GlobalExceptionHandler;
import com.delta.common.file.controller.ImageThumbnailController;
import com.delta.common.file.service.impl.LocalFileServiceImpl;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.common.redis.service.RedisService;
import com.delta.common.utils.ProductDetailMedia;
import com.delta.product.controller.ProductController;
import com.delta.product.enums.ProductLimitTypeEnum;
import com.delta.product.service.CategoryService;
import com.delta.product.service.RecommendCategoryService;
import com.delta.product.service.impl.ProductServiceImpl;
import com.delta.system.controller.SysConfigController;
import com.delta.system.service.impl.SysConfigServiceImpl;
import com.delta.user.controller.AppProductController;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.*;
import java.time.LocalDateTime;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes=PresentationIntegrationTest.Config.class, properties={
    "spring.profiles.active=test", "spring.datasource.url=jdbc:h2:mem:presentation;MODE=MySQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.datasource.type=com.zaxxer.hikari.HikariDataSource"
})
@AutoConfigureMockMvc(addFilters=false)
class PresentationIntegrationTest {
    @Configuration
    @EnableAutoConfiguration(excludeName={"com.alibaba.druid.spring.boot3.autoconfigure.DruidDataSourceAutoConfigure"})
    @MapperScan({"com.delta.product.mapper","com.delta.common.mapper","com.delta.system.mapper"})
    @Import({ProductController.class, ProductServiceImpl.class, AppProductController.class, ImageThumbnailController.class,
        GlobalExceptionHandler.class, SysConfigController.class, SysConfigServiceImpl.class,
        com.delta.admin.config.StaffPermissionConfig.class, com.delta.common.security.service.StaffPermissions.class})
    static class Config {
        @Bean MybatisPlusInterceptor pagination() { var plugin=new MybatisPlusInterceptor(); plugin.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL)); return plugin; }
    }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockBean RedisService redis;
    @org.springframework.boot.test.mock.mockito.MockBean com.delta.product.service.ProductSkuService skus;
    @Autowired JdbcTemplate jdbc;
    @Autowired CrossModuleMapper crossModuleMapper;
    @Autowired ImageThumbnailController thumbnails;
    @MockBean CategoryService categories;
    @MockBean RecommendCategoryService recommends;
    @TempDir Path directory;
    private final String imagePath="2026/10/24/0123456789abcdef0123456789abcdef.png";

    @BeforeEach void setup() {
        ReflectionTestUtils.setField(thumbnails,"uploadPath",directory.toString());
        jdbc.execute("DROP TABLE IF EXISTS product");
        jdbc.execute("CREATE TABLE product(id BIGINT AUTO_INCREMENT PRIMARY KEY, category_id BIGINT, name VARCHAR(80), subtitle VARCHAR(80), description CLOB, service_content VARCHAR(512),service_duration VARCHAR(80),service_method VARCHAR(160),service_notice VARCHAR(300), detail CLOB, cover_image VARCHAR(512), images CLOB, detail_media VARCHAR(256), card_media VARCHAR(256), price DECIMAL(10,2),status INT,sort_order INT,sales_count INT,is_recommend INT,recommend_category_id BIGINT,avg_rating DECIMAL(3,2),review_count INT,commission_rate DECIMAL(4,2),per_user_limit_type INT,per_user_limit_enabled INT,per_user_limit_count INT,pre_order_notice CLOB, min_order_quantity INT NOT NULL DEFAULT 1, max_order_quantity INT NOT NULL DEFAULT 0, virtual_sales INT NOT NULL DEFAULT 0, show_sales BOOLEAN NOT NULL DEFAULT TRUE, price_hike_enabled BOOLEAN NOT NULL DEFAULT FALSE, price_hike_step_sales INT, price_hike_amount DECIMAL(10,2), price_hike_cap DECIMAL(10,2), lucky_wheel_enabled BOOLEAN NOT NULL DEFAULT FALSE, lucky_wheel_id BIGINT,deleted INT DEFAULT 0,created_at TIMESTAMP,updated_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS product_sku(product_id BIGINT,price DECIMAL(10,2),enabled BOOLEAN,available_stock BIGINT)");
        jdbc.execute("DROP TABLE IF EXISTS lucky_wheel_activity");
        jdbc.execute("CREATE TABLE lucky_wheel_activity(id BIGINT PRIMARY KEY,enabled BOOLEAN)");
        jdbc.execute("INSERT INTO product(id,category_id,name,price,status,sort_order,sales_count,is_recommend,recommend_category_id,created_at) VALUES (1,7,'first',50,1,2,20,1,3,'2026-10-01'),(2,7,'second',10,1,1,80,1,3,'2026-10-02'),(3,8,'third',100,1,1,80,1,4,'2026-10-03'),(4,7,'hidden',1,0,0,999,1,3,'2026-10-04')");
        jdbc.execute("DROP TABLE IF EXISTS `order`");
        jdbc.execute("CREATE TABLE `order`(id BIGINT PRIMARY KEY,user_id BIGINT,product_id BIGINT,status VARCHAR(32),created_at TIMESTAMP)");
        jdbc.execute("DROP TABLE IF EXISTS sys_config");
        jdbc.execute("CREATE TABLE sys_config(id BIGINT PRIMARY KEY, config_key VARCHAR(128) NOT NULL UNIQUE, config_value CLOB, config_name VARCHAR(128), value_type VARCHAR(20), config_group VARCHAR(64), remark VARCHAR(256), created_at TIMESTAMP, updated_at TIMESTAMP)");
        jdbc.update("INSERT INTO sys_config(id,config_key,config_value) VALUES (1,?,?)", ProductDetailMedia.SITE_KEY, ProductDetailMedia.DEFAULT);
    }
    @Test void allSortsUseActualDatabaseValuesAndStableTies() throws Exception {
        for (String[] item : new String[][]{{"sort","asc","3,2,1"},{"sales","desc","3,2,1"},{"newest","desc","3,2,1"},{"price","asc","2,1,3"},{"price","desc","3,1,2"}}) {
            var result=mvc.perform(get("/product/list").param("orderBy",item[0]).param("orderDir",item[1])).andExpect(status().isOk()).andReturn();
            var json=new com.fasterxml.jackson.databind.ObjectMapper().readTree(result.getResponse().getContentAsString());
            String ids=java.util.stream.StreamSupport.stream(json.path("data").path("records").spliterator(),false).map(row->row.path("id").asText()).collect(java.util.stream.Collectors.joining(","));
            assertThat(ids).isEqualTo(item[2]);
        }
    }
    @Test void editableServiceFactsRoundTripIndependentlyAndCopyToDraft() throws Exception {
        String fields = """
                {"id":1,"serviceDuration":"30–60 分钟","serviceMethod":"游戏内组队","serviceNotice":"按时上线","serviceContent":"协同护航","detail":"<p>图文详情</p>"}
                """;
        mvc.perform(put("/product").contentType("application/json").content(fields)).andExpect(jsonPath("$.code").value(200));
        mvc.perform(get("/app/product/1")).andExpect(jsonPath("$.data.product.serviceDuration").value("30–60 分钟"))
            .andExpect(jsonPath("$.data.product.serviceMethod").value("游戏内组队"))
            .andExpect(jsonPath("$.data.product.serviceNotice").value("按时上线"));
        mvc.perform(post("/product/batch/copy").contentType("application/json").content("{\"ids\":[1]}")).andExpect(jsonPath("$.code").value(200));
        org.junit.jupiter.api.Assertions.assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM product WHERE status=0 AND service_content='协同护航' AND service_notice='按时上线' AND service_duration='30–60 分钟' AND service_method='游戏内组队'", Integer.class));
        mvc.perform(put("/product").contentType("application/json").content("{\"id\":1,\"serviceDuration\":\"  \"}")).andExpect(jsonPath("$.code").value(200));
        mvc.perform(get("/app/product/1")).andExpect(jsonPath("$.data.product.serviceDuration").value(""))
            .andExpect(jsonPath("$.data.product.serviceNotice").value("按时上线"));
        mvc.perform(put("/product").contentType("application/json").content("{\"id\":1,\"serviceNotice\":\""+ "长".repeat(301) +"\"}")).andExpect(jsonPath("$.code").value(400));
    }

    @Test void detailMediaOverrideRoundTripsAndClearsToNullWithoutChangingSiteDefault() throws Exception {
        String contain = "{\"mode\":\"contain\"}";
        String custom = "{\"mode\":\"custom\",\"ratio\":\"3:4\",\"maxHeight\":240,\"fit\":\"scale-down\",\"align\":\"top\",\"radius\":12}";
        mvc.perform(get("/system/config/site")).andExpect(jsonPath("$.data.product_detail_media").value(ProductDetailMedia.DEFAULT));
        mvc.perform(put("/system/config/batch").contentType("application/json")
                .content(json.createArrayNode().add(json.createObjectNode().put("id", 1).put("configValue", contain)).toString()))
                .andExpect(jsonPath("$.code").value(200));
        mvc.perform(get("/system/config/site")).andExpect(jsonPath("$.data.product_detail_media").value(contain));
        mvc.perform(get("/app/product/1")).andExpect(jsonPath("$.data.detailMediaDefault").value(contain))
                .andExpect(jsonPath("$.data.product.detailMedia").doesNotExist());
        writeProductMedia(custom, 200);
        mvc.perform(put("/product").contentType("application/json").content("{\"id\":1,\"subtitle\":\"Updated\"}"))
                .andExpect(jsonPath("$.code").value(200));
        mvc.perform(get("/app/product/1")).andExpect(jsonPath("$.data.detailMediaDefault").value(contain))
                .andExpect(jsonPath("$.data.product.detailMedia").value(custom));
        mvc.perform(post("/product/batch/copy").contentType("application/json").content("{\"ids\":[1]}"))
                .andExpect(jsonPath("$.code").value(200));
        assertThat(jdbc.queryForObject("SELECT detail_media FROM product WHERE name='first（副本）'", String.class)).isEqualTo(custom);
        String original = "{\"mode\":\"original\"}";
        mvc.perform(put("/system/config").contentType("application/json")
                .content(json.createObjectNode().put("id", 1).put("configValue", original).toString()))
                .andExpect(jsonPath("$.code").value(200));
        mvc.perform(get("/system/config/site")).andExpect(jsonPath("$.data.product_detail_media").value(original));
        mvc.perform(get("/app/product/1")).andExpect(jsonPath("$.data.detailMediaDefault").value(original))
                .andExpect(jsonPath("$.data.product.detailMedia").value(custom));
        writeProductMedia("", 200);
        assertThat(jdbc.queryForObject("SELECT detail_media FROM product WHERE id=1", String.class)).isNull();
        mvc.perform(get("/app/product/1")).andExpect(jsonPath("$.data.detailMediaDefault").value(original))
                .andExpect(jsonPath("$.data.product.detailMedia").doesNotExist());
        mvc.perform(get("/app/product/4")).andExpect(jsonPath("$.code").value(500));
        mvc.perform(get("/app/product/4")).andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test void siteFontRequiresAnEnumAndReadsBackTheSavedSelection() throws Exception {
        mvc.perform(get("/system/config/site")).andExpect(jsonPath("$.data.site_font_family").value("system"));
        jdbc.update("INSERT INTO sys_config(id,config_key,config_value) VALUES (12,'site_font_family','system')");
        var setting = json.createObjectNode().put("id", 12);
        for (String font : new String[]{"lxgw-wenkai","smiley-sans","source-han-sans","source-han-serif","source-han-sans-heavy","resource-han-rounded","system"}) {
            mvc.perform(put("/system/config").contentType("application/json").content(setting.put("configValue", font).toString()))
                    .andExpect(jsonPath("$.code").value(200));
            mvc.perform(get("/system/config/site")).andExpect(jsonPath("$.data.site_font_family").value(font));
        }
        for (String bad : new String[]{"", "inherit", "url(https://example.invalid/font)", "SYSTEM"}) {
            mvc.perform(put("/system/config").contentType("application/json").content(setting.put("configValue", bad).toString()))
                    .andExpect(jsonPath("$.code").value(400));
        }
        assertThat(jdbc.queryForObject("SELECT config_value FROM sys_config WHERE id=12", String.class)).isEqualTo("system");
    }

    @Test void bannerSettingsRejectInvalidWritesAndReadBackThroughThePublicEndpoint() throws Exception {
        String[][] settings = {
                {"banner_image_fit", "cover", "auto", "url(x)"},
                {"banner_aspect_ratio", "2.35/1", "4/3", "calc(1)"},
                {"banner_transition", "slide", "card", "initial"},
                {"banner_autoplay", "true", "false", "yes"},
                {"banner_interval_ms", "4500", "15000", "15001"},
                {"banner_loop", "true", "false", "1"},
                {"banner_indicators_visible", "true", "false", "TRUE"}
        };
        for (int i = 0; i < settings.length; i++) {
            String[] s = settings[i];
            long id = 100 + i;
            mvc.perform(get("/system/config/site")).andExpect(jsonPath("$.data." + s[0]).value(s[1]));
            jdbc.update("INSERT INTO sys_config(id,config_key,config_value) VALUES (?,?,?)", id, s[0], s[1]);
            var row = json.createObjectNode().put("id", id).put("configValue", s[2]);
            mvc.perform(put("/system/config/batch").contentType("application/json")
                    .content(json.createArrayNode().add(row).toString())).andExpect(jsonPath("$.code").value(200));
            row.put("configValue", s[3]);
            mvc.perform(put("/system/config").contentType("application/json")
                    .content(row.toString())).andExpect(jsonPath("$.code").value(400));
            mvc.perform(get("/system/config/site")).andExpect(jsonPath("$.data." + s[0]).value(s[2]));
            jdbc.update("UPDATE sys_config SET config_value=? WHERE id=?", s[3], id);
            mvc.perform(get("/system/config/site")).andExpect(jsonPath("$.data." + s[0]).value(s[1]));
        }
        var interval = json.createObjectNode().put("id", 104);
        for (String bad : new String[]{"1999", "2000.0", "4s", "2e3", "+3000", "003000", "999999999999"}) {
            mvc.perform(put("/system/config").contentType("application/json")
                    .content(interval.put("configValue", bad).toString())).andExpect(jsonPath("$.code").value(400));
        }
        mvc.perform(put("/system/config").contentType("application/json")
                .content(interval.put("configValue", "2000").toString())).andExpect(jsonPath("$.code").value(200));
        mvc.perform(get("/system/config/site")).andExpect(jsonPath("$.data.banner_interval_ms").value("2000"));
    }

    @Test void demoCannotReadOrWriteInternalBannerSettings() throws Exception {
        jdbc.execute("CREATE TABLE IF NOT EXISTS staff_role(code VARCHAR(32), enabled INT, permissions VARCHAR(256))");
        jdbc.execute("CREATE TABLE IF NOT EXISTS staff_role_member(admin_id BIGINT, role_code VARCHAR(32))");
        jdbc.update("DELETE FROM staff_role WHERE code='demo'");
        jdbc.update("DELETE FROM staff_role_member WHERE admin_id=991");
        jdbc.update("INSERT INTO staff_role VALUES ('demo', 1, ?)", "[\"*\",\"demo.read\"]");
        jdbc.update("INSERT INTO staff_role_member VALUES (991, 'demo')");
        jdbc.update("INSERT INTO sys_config(id,config_key,config_value) VALUES (100,'banner_image_fit','cover')");
        var context = org.springframework.security.core.context.SecurityContextHolder.getContext();
        context.setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
            java.util.Map.of("userId",991L,"userType","ADMIN"), null, java.util.List.of()));
        try {
            mvc.perform(get("/system/config/list")).andExpect(jsonPath("$.code").value(403));
            mvc.perform(put("/system/config/batch").contentType("application/json")
                    .content("[{\"id\":100,\"configValue\":\"contain\"}]")).andExpect(jsonPath("$.code").value(403));
            mvc.perform(get("/system/config/site")).andExpect(jsonPath("$.data.banner_image_fit").value("cover"));
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test void mediaRejectsInvalidValuesBeforeEitherWrite() throws Exception {
        String custom = "{\"mode\":\"custom\",\"height\":160,\"fit\":\"cover\",\"align\":\"center\",\"radius\":12}";
        for (String invalid : new String[]{"null", "{\"mode\":\"cover\",\"css\":\"background:url(x)\"}",
                "{\"mode\":\"cover\",\"mode\":\"fill\"}", "{\"mode\":\"cover\"}{}",
                custom.replace("160", "721"), custom.replace("160", "160.0"), custom.replace("160", "\"160\""),
                custom.replace("160", "95"), custom.replace("160", "4294967296"), custom.replace("12", "-1"),
                custom.replace("\"height\":160", "\"height\":160,\"ratio\":\"16:9\""),
                custom.replace("\"height\":160", "\"height\":160,\"maxHeight\":120"),
                custom.replace("\"height\":160", "\"ratio\":\"calc(1)\""),
                custom.replace("\"center\"", "\"top 2px\""), custom.replace("\"cover\"", "\"initial\"")}) {
            writeProductMedia(invalid, 400);
            mvc.perform(put("/system/config").contentType("application/json")
                    .content(json.createObjectNode().put("id", 1).put("configKey", "ignored.client.key")
                            .put("configValue", invalid).toString())).andExpect(jsonPath("$.code").value(400));
        }
        assertThat(jdbc.queryForObject("SELECT detail_media FROM product WHERE id=1", String.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT config_value FROM sys_config WHERE id=1", String.class)).isEqualTo(ProductDetailMedia.DEFAULT);
    }

    @Test void cardMediaValidatesBothConfigAndProductAndClearsIndependentlyFromDetail() throws Exception {
        String original = "{\"mode\":\"original\"}";
        String custom = "{\"mode\":\"custom\",\"ratio\":\"4:3\",\"maxHeight\":140,\"fit\":\"fill\",\"align\":\"bottom\",\"radius\":9}";
        jdbc.update("INSERT INTO sys_config(id,config_key,config_value) VALUES (12,?,?)", ProductDetailMedia.CARD_SITE_KEY, ProductDetailMedia.DEFAULT);
        var setting = json.createObjectNode().put("id", 12);
        mvc.perform(put("/system/config").contentType("application/json").content(setting.put("configValue", original).toString()))
                .andExpect(jsonPath("$.code").value(200));
        mvc.perform(get("/system/config/site")).andExpect(jsonPath("$.data.product_card_media").value(original))
                .andExpect(jsonPath("$.data.product_detail_media").value(ProductDetailMedia.DEFAULT));
        var input = json.createObjectNode().put("id", 1);
        mvc.perform(put("/product").contentType("application/json").content(input.put("cardMedia", custom).toString()))
                .andExpect(jsonPath("$.code").value(200));
        mvc.perform(get("/product/list")).andExpect(jsonPath("$.data.records[?(@.id == 1)].cardMedia").value(org.hamcrest.Matchers.hasItem(custom)));
        for (String bad : new String[]{custom.replace("140", "95"), custom.replace("bottom", "top 2px"), "{\"mode\":\"fill\",\"css\":\"x\"}"}) {
            mvc.perform(put("/system/config").contentType("application/json").content(setting.put("configValue", bad).toString()))
                    .andExpect(jsonPath("$.code").value(400));
            mvc.perform(put("/product").contentType("application/json").content(input.put("cardMedia", bad).toString()))
                    .andExpect(jsonPath("$.code").value(400));
        }
        assertThat(jdbc.queryForObject("SELECT card_media FROM product WHERE id=1", String.class)).isEqualTo(custom);
        writeProductMedia(original, 200);
        mvc.perform(put("/product").contentType("application/json").content(input.put("cardMedia", "").toString()))
                .andExpect(jsonPath("$.code").value(200));
        assertThat(jdbc.queryForObject("SELECT card_media FROM product WHERE id=1", String.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT detail_media FROM product WHERE id=1", String.class)).isEqualTo(original);
    }

    private void writeProductMedia(String media, int code) throws Exception {
        mvc.perform(put("/product").contentType("application/json")
                .content(json.createObjectNode().put("id", 1).put("detailMedia", media).toString()))
                .andExpect(jsonPath("$.code").value(code));
    }

    @Test void sortFiltersPaginationAndPublicStatusComposeCorrectly() throws Exception {
        mvc.perform(get("/product/list").param("categoryId","7").param("orderBy","price").param("orderDir","desc").param("pageSize","1").param("pageNum","2").param("status","0"))
            .andExpect(jsonPath("$.data.total").value(2)).andExpect(jsonPath("$.data.records[0].id").value(2));
        mvc.perform(get("/product/list").param("orderBy","price; DROP TABLE product").param("orderDir","desc; DROP TABLE product"))
            .andExpect(jsonPath("$.data.total").value(3));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM product",Integer.class)).isEqualTo(4);
    }
    @Test void recommendationsAndAlternateAppEndpointShareSorting() throws Exception {
        mvc.perform(get("/product/recommend").param("categoryId","3").param("orderBy","price").param("orderDir","desc"))
            .andExpect(jsonPath("$.data.length()").value(2)).andExpect(jsonPath("$.data[0].id").value(1));
        mvc.perform(get("/app/product/list").param("sort","price_desc"))
            .andExpect(jsonPath("$.data.records[0].id").value(3));
    }
    @Test void productBatchUpdatesAreAppliedTogether() throws Exception {
        var category=new com.delta.product.entity.Category();category.setId(8L);category.setStatus(1);when(categories.getById(8L)).thenReturn(category);
        mvc.perform(post("/product/batch/status").contentType("application/json").content("{\"ids\":[1,2],\"status\":0}"))
                .andExpect(jsonPath("$.data.success").value(2)).andExpect(jsonPath("$.data.failed").value(0));
        assertThat(jdbc.queryForList("SELECT status FROM product WHERE id IN (1,2)",Integer.class)).containsOnly(0);
        mvc.perform(post("/product/batch/category").contentType("application/json").content("{\"ids\":[1,2],\"categoryId\":8}"))
                .andExpect(jsonPath("$.data.success").value(2));
        assertThat(jdbc.queryForList("SELECT category_id FROM product WHERE id IN (1,2)",Long.class)).containsOnly(8L);
        mvc.perform(post("/product/batch/price").contentType("application/json").content("{\"ids\":[1,2],\"mode\":\"PERCENT\",\"value\":10}"))
                .andExpect(jsonPath("$.data.success").value(2));
        assertThat(jdbc.queryForObject("SELECT price FROM product WHERE id=1",java.math.BigDecimal.class)).isEqualByComparingTo("55.00");
        assertThat(jdbc.queryForObject("SELECT price FROM product WHERE id=2",java.math.BigDecimal.class)).isEqualByComparingTo("11.00");
    }
    @Test void productBatchCopyCreatesDraftsAndDeleteIsSoft() throws Exception {
        mvc.perform(post("/product/batch/copy").contentType("application/json").content("{\"ids\":[1,2]}"))
                .andExpect(jsonPath("$.data.success").value(2));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM product WHERE deleted=0 AND name LIKE '%（副本）'",Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT status FROM product WHERE deleted=0 AND name LIKE '%（副本）'",Integer.class)).containsOnly(0);
        mvc.perform(post("/product/batch/delete").contentType("application/json").content("{\"ids\":[1,2]}"))
                .andExpect(jsonPath("$.data.success").value(2));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM product WHERE deleted=0",Integer.class)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM product",Integer.class)).isEqualTo(6);
    }
    @Test void productBatchRejectsMissingDuplicateEmptyAndDisabledCategoryWithoutPartialWrites() throws Exception {
        mvc.perform(post("/product/batch/status").contentType("application/json").content("{\"ids\":[1,999],\"status\":0}"))
                .andExpect(jsonPath("$.code").value(409));
        assertThat(jdbc.queryForObject("SELECT status FROM product WHERE id=1",Integer.class)).isEqualTo(1);
        mvc.perform(post("/product/batch/status").contentType("application/json").content("{\"ids\":[1,1],\"status\":0}"))
                .andExpect(jsonPath("$.code").value(400));
        mvc.perform(post("/product/batch/status").contentType("application/json").content("{\"ids\":[],\"status\":0}"))
                .andExpect(jsonPath("$.code").value(400));
        var disabled=new com.delta.product.entity.Category();disabled.setId(7L);disabled.setStatus(0);when(categories.getById(7L)).thenReturn(disabled);
        mvc.perform(post("/product/batch/category").contentType("application/json").content("{\"ids\":[1],\"categoryId\":7}"))
                .andExpect(jsonPath("$.code").value(409));
        assertThat(jdbc.queryForObject("SELECT category_id FROM product WHERE id=1",Long.class)).isEqualTo(7L);
    }
    private byte[] image(boolean transparent,int width,int height) throws Exception {
        var image=new BufferedImage(width,height,transparent?BufferedImage.TYPE_INT_ARGB:BufferedImage.TYPE_INT_RGB);
        for(int y=0;y<height;y++) for(int x=0;x<width;x++) image.setRGB(x,y,(transparent?0x80000000:0xff000000)|(x%256<<16)|(y%256<<8)|120);
        var output=new ByteArrayOutputStream(); ImageIO.write(image,"png",output); return output.toByteArray();
    }
    @Test void thumbnailReducesExistingImagesAndUsesCache() throws Exception {
        Path source=directory.resolve(imagePath); Files.createDirectories(source.getParent()); byte[] original=image(false,1400,900); Files.write(source,original);
        String url="/file/thumbnail/320/"+imagePath;
        var response=mvc.perform(get(url)).andExpect(status().isOk()).andExpect(content().contentType("image/jpeg"))
                .andExpect(header().string("Cache-Control",org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("max-age="),
                        org.hamcrest.Matchers.containsString("public"),
                        org.hamcrest.Matchers.containsString("immutable"),
                        org.hamcrest.Matchers.containsString("stale-while-revalidate="))))
                .andReturn().getResponse();
        var decoded=ImageIO.read(new ByteArrayInputStream(response.getContentAsByteArray()));
        assertThat(decoded.getWidth()).isEqualTo(320); assertThat(decoded.getHeight()).isEqualTo(206);
        assertThat(response.getContentAsByteArray().length).isLessThan(original.length);
        mvc.perform(get(url)).andExpect(content().bytes(response.getContentAsByteArray()));
        mvc.perform(get(url).header("If-None-Match",response.getHeader("ETag"))).andExpect(status().isNotModified());
        assertThat(Files.readAllBytes(source)).isEqualTo(original);
    }
    @Test void thumbnailRejectsUnboundedSizesAndPrivatePaths() throws Exception {
        mvc.perform(get("/file/thumbnail/999/"+imagePath)).andExpect(status().isNotFound());
        mvc.perform(get("/file/thumbnail/320/wxpay/10/24/0123456789abcdef0123456789abcdef.png")).andExpect(status().isNotFound());
        mvc.perform(get("/file/thumbnail/320/2026/10/24/secrets.txt")).andExpect(status().isNotFound());
    }
    @Test void uploadsCompressPhotosAndKeepTransparency() throws Exception {
        var files=new LocalFileServiceImpl(); ReflectionTestUtils.setField(files,"uploadPath",directory.toString()); ReflectionTestUtils.setField(files,"urlPrefix","/file/");
        String photo=files.upload(new MockMultipartFile("file","photo.png","image/png",image(false,2400,1200)));
        assertThat(photo).endsWith(".jpg");
        var decoded=ImageIO.read(directory.resolve(photo.substring(6)).toFile()); assertThat(decoded.getWidth()).isEqualTo(1920); assertThat(decoded.getHeight()).isEqualTo(960);
        String logo=files.upload(new MockMultipartFile("file","logo.png","image/png",image(true,100,100)));
        assertThat(logo).endsWith(".png"); assertThat(ImageIO.read(directory.resolve(logo.substring(6)).toFile()).getColorModel().hasAlpha()).isTrue();
        assertThatThrownBy(()->files.upload(new MockMultipartFile("file","fake.png","image/png","not an image".getBytes()))).isInstanceOf(com.delta.common.exception.BusinessException.class);
    }
    @Test void dailyPurchaseLimitCountsOnlySuccessfulOrdersWithinRolling24Hours() {
        LocalDateTime now=LocalDateTime.of(2026,10,25,12,0);
        jdbc.update("INSERT INTO `order` VALUES (1,71,1,'PAID',?)",now.minusHours(1));
        jdbc.update("INSERT INTO `order` VALUES (2,71,1,'COMPLETED',?)",now.minusHours(25));
        jdbc.update("INSERT INTO `order` VALUES (3,71,1,'PENDING_PAYMENT',?)",now.minusHours(1));
        ProductLimitTypeEnum daily=ProductLimitTypeEnum.fromCode(4);
        assertThat(daily).isEqualTo(ProductLimitTypeEnum.DAILY);
        assertThat(daily.getLabel()).isEqualTo("一日限购一次");
        assertThat(daily.resolveWindowStart(now)).isEqualTo(now.minusDays(1));
        assertThat(daily.getExceededMessage()).contains("24小时");
        assertThat(crossModuleMapper.countUserProductOrdersSince(71L,1L,daily.resolveWindowStart(now))).isEqualTo(1);
    }

    @Test
    void productRulesRejectInvalidCombinationAndReturnOnlySanitizedNoticeToBuyers() throws Exception {
        mvc.perform(put("/product").contentType("application/json").content("""
                {"id":1,"minOrderQuantity":3,"maxOrderQuantity":2}
                """)).andExpect(jsonPath("$.code").value(400));
        mvc.perform(put("/product").contentType("application/json").content("""
                {"id":1,"luckyWheelEnabled":true,"luckyWheelId":999}
                """)).andExpect(jsonPath("$.code").value(400));
        jdbc.update("INSERT INTO lucky_wheel_activity(id,enabled) VALUES(1,TRUE),(2,FALSE)");
        mvc.perform(put("/product").contentType("application/json").content("""
                {"id":1,"luckyWheelEnabled":true,"luckyWheelId":2}
                """)).andExpect(jsonPath("$.code").value(400));
        mvc.perform(put("/product").contentType("application/json").content("""
                {"id":1,"luckyWheelEnabled":true,"luckyWheelId":1,"minOrderQuantity":2,"maxOrderQuantity":4,
                 "virtualSales":1000,"showSales":false,"salesCount":99999,
                 "preOrderNotice":"<p><strong>请阅读</strong><img src='javascript:bad()' onerror='bad()'></p>"}
                """)).andExpect(jsonPath("$.code").value(200));
        mvc.perform(get("/app/product/1")).andExpect(jsonPath("$.data.product.preOrderNotice").value("<p><strong>请阅读</strong></p>"))
                .andExpect(jsonPath("$.data.product.noticeRevision").isString())
                .andExpect(jsonPath("$.data.product.virtualSales").doesNotExist())
                .andExpect(jsonPath("$.data.product.salesCount").value(20))
                .andExpect(jsonPath("$.data.product.showSales").value(false));
        mvc.perform(put("/product").contentType("application/json").content("""
                {"id":1,"preOrderNotice":null,"luckyWheelEnabled":false,"luckyWheelId":null}
                """)).andExpect(jsonPath("$.code").value(200));
        mvc.perform(get("/app/product/1")).andExpect(jsonPath("$.data.product.preOrderNotice").doesNotExist())
                .andExpect(jsonPath("$.data.product.noticeRevision").doesNotExist())
                .andExpect(jsonPath("$.data.product.luckyWheelId").doesNotExist())
                .andExpect(jsonPath("$.data.product.minOrderQuantity").value(2));
    }
}
